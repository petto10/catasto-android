#!/usr/bin/env python3
"""Verify public catasto-data assets and prepare real Android test fixtures."""

import argparse
from contextlib import closing
import gzip
import hashlib
import json
from pathlib import Path
import shutil
import sqlite3
import struct
import tempfile
from urllib.parse import urlparse
from urllib.request import urlopen
import zipfile


MANIFEST_URL = "https://github.com/petto10/catasto-data/releases/latest/download/manifest.json"
MEMBERS = {"catasto.gpkg", "catasto.pmtiles", "pacchetto.json", "DATA-LICENSE.md"}
LAYER_NAMES = {"particelle", "fogli"}
CHECKS = (
    ("CO", "A898", "CO", 4, "1", "A898_000400.1", 8.940744843221141, 45.835586),
    ("MI", "F205", "MI", 390, "H", "F205_039000.H", 9.191, 45.4641),
    ("MI", "F704", "MB", 56, "417", "F704_005600.417", 9.275, 45.583),
)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def download_assets(path, package):
    assets = package.get("assets", [package])
    require(bool(assets), f"{path.name}: lista di asset vuota")
    total_hash = hashlib.sha256()
    total_size = 0
    with path.open("wb") as target:
        for asset in assets:
            url = urlparse(asset["url"])
            require(
                url.scheme == "https"
                and url.netloc == "github.com"
                and url.path.startswith("/petto10/catasto-data/releases/download/"),
                f"URL dell'asset non valida: {asset['url']}",
            )
            size = 0
            digest = hashlib.sha256()
            with urlopen(asset["url"], timeout=90) as response:
                while chunk := response.read(1024 * 1024):
                    size += len(chunk)
                    require(size <= asset["size_bytes"], f"{path.name}: asset troppo grande")
                    digest.update(chunk)
                    total_hash.update(chunk)
                    target.write(chunk)
            require(size == asset["size_bytes"], f"{path.name}: dimensione dell'asset errata")
            require(digest.hexdigest() == asset["sha256"], f"{path.name}: SHA-256 dell'asset errato")
            total_size += size
    require(total_size == package["size_bytes"], f"{path.name}: dimensione totale errata")
    require(total_hash.hexdigest() == package["sha256"], f"{path.name}: SHA-256 totale errato")


def sqlite_readonly(path):
    return closing(sqlite3.connect(path.resolve().as_uri() + "?mode=ro", uri=True))


def check_integrity(db, path):
    require(db.execute("PRAGMA integrity_check").fetchall() == [("ok",)], f"{path.name}: SQLite non integro")


def verify_tiles(path):
    with path.open("rb") as stream:
        header = stream.read(127)
        require(len(header) == 127 and header[:8] == b"PMTiles\x03", "Header PMTiles v3 non valido")
        metadata_offset, metadata_length = struct.unpack_from("<QQ", header, 24)
        require(
            127 <= metadata_offset and metadata_offset + metadata_length <= path.stat().st_size,
            "Metadati PMTiles fuori dai limiti",
        )
        stream.seek(metadata_offset)
        metadata = stream.read(metadata_length)
    compression, tile_type, min_zoom, max_zoom = header[97], header[99], header[100], header[101]
    require(compression in (1, 2), "Compressione interna PMTiles diversa da none/gzip")
    require(tile_type == 1 and (min_zoom, max_zoom) == (12, 16), "Tile PMTiles attese: MVT, zoom 12–16")
    if compression == 2:
        metadata = gzip.decompress(metadata)
    names = {layer["id"] for layer in json.loads(metadata)["vector_layers"]}
    require(names == LAYER_NAMES, "Livelli PMTiles diversi da particelle e fogli")


def extract_package(archive, directory, entry):
    with zipfile.ZipFile(archive) as source:
        require(sorted(source.namelist()) == sorted(MEMBERS), f"{archive.name}: contenuto ZIP incompatibile")
        for name in MEMBERS:
            size = source.getinfo(name).file_size
            if name in entry["size_bytes"]:
                require(size == entry["size_bytes"][name], f"{archive.name}: dimensione errata di {name}")
            else:
                require(size <= 1024 * 1024, f"{archive.name}: metadati troppo grandi")
            with source.open(name) as file, (directory / name).open("wb") as target:
                shutil.copyfileobj(file, target)
    metadata = json.loads((directory / "pacchetto.json").read_bytes())
    for key in ("region", "area_code", "cadastral_code", "bbox", "size_bytes", "layers", "source_crs", "license"):
        require(metadata[key] == entry[key], f"{archive.name}: campo {key} diverso dal manifest")


def catalog_candidates(db, lon, lat):
    return db.execute(
        """SELECT m.cadastral_code, m.province_code, m.geom
             FROM municipality_rtree r JOIN municipalities m ON m.id = r.id
            WHERE r.minx <= ? AND r.maxx >= ? AND r.miny <= ? AND r.maxy >= ?""",
        (lon, lon, lat, lat),
    ).fetchall()


def parcel_candidates(db, lon, lat):
    return db.execute(
        """SELECT p.NATIONALCADASTRALREFERENCE, p.geom
             FROM rtree_particelle_geom r JOIN particelle p ON p.fid = r.id
            WHERE r.minx <= ? AND r.maxx >= ? AND r.miny <= ? AND r.maxy >= ?""",
        (lon, lon, lat, lat),
    ).fetchall()


def geometry_check(path, catalog_rows, parcel_rows, expected_code, expected_reference, lon, lat):
    from osgeo import gdal, ogr, osr

    def contains(blob, point):
        geometry = ogr.CreateGeometryFromWkb(blob)
        if not geometry.IsValid():
            geometry = geometry.MakeValid()
        return geometry.Intersects(point)

    gdal.UseExceptions()
    osr.UseExceptions()
    tiles = gdal.OpenEx(str(path), gdal.OF_VECTOR, allowed_drivers=["PMTiles"])
    decoded_tiles = set()
    for index in range(tiles.GetLayerCount()):
        layer = tiles.GetLayerByIndex(index)
        if layer.GetNextFeature() is not None:
            decoded_tiles.add(layer.GetName())
    require(decoded_tiles == LAYER_NAMES, f"{path}: GDAL non legge entrambi i livelli")

    point = ogr.Geometry(ogr.wkbPoint)
    point.AddPoint_2D(lon, lat)
    require(
        expected_code in [code for code, _, blob in catalog_rows if contains(blob, point)],
        f"{expected_code}: il confine Istat non contiene il punto di prova",
    )
    envelope_bytes = {0: 0, 1: 32, 2: 48, 3: 48, 4: 64}
    matches = []
    for reference, blob in parcel_rows:
        require(blob[:2] == b"GP", f"{expected_code}: header geometria GeoPackage non valido")
        offset = 8 + envelope_bytes[(blob[3] >> 1) & 7]
        if contains(blob[offset:], point):
            matches.append(reference)
    require(expected_reference in matches, f"{expected_code}: la particella non contiene il punto di prova")


def verify_municipality(directory, entry, check, catalog, check_gdal):
    _, code, province, sheet, parcel, reference, lon, lat = check
    archive = directory / f"catasto-lombardia-{entry['area_code'].lower()}-{code}.zip"
    download_assets(archive, entry["package"])
    extract_package(archive, directory, entry)
    tiles = directory / "catasto.pmtiles"
    verify_tiles(tiles)
    database = directory / "catasto.gpkg"
    with sqlite_readonly(database) as db:
        check_integrity(db, database)
        for layer in sorted(LAYER_NAMES):
            row = db.execute(
                "SELECT s.organization, s.organization_coordsys_id FROM gpkg_geometry_columns g "
                "JOIN gpkg_spatial_ref_sys s USING (srs_id) WHERE g.table_name = ? AND g.column_name = 'geom'",
                (layer,),
            ).fetchone()
            require(row == ("EPSG", 6706), f"{code}: CRS inatteso per {layer}")
            # Layer names are constants above and never come from the release.
            count = db.execute(f"SELECT count(*) FROM {layer}").fetchone()[0]
            spatial_count = db.execute(f"SELECT count(*) FROM rtree_{layer}_geom").fetchone()[0]
            require(count == spatial_count == entry["layers"][layer], f"{code}: conteggio non valido per {layer}")
        references = db.execute(
            """SELECT NATIONALCADASTRALREFERENCE FROM particelle
                WHERE catasto_comune = ? AND catasto_sezione = '' AND catasto_foglio = ?
                  AND catasto_particella = ?""",
            (code, sheet, parcel),
        ).fetchall()
        require((reference,) in references, f"{code}: riferimento di prova assente")
        by_point = parcel_candidates(db, lon, lat)
        require(reference in [row[0] for row in by_point], f"{code}: candidato R-Tree assente")
        require(not parcel_candidates(db, 0, 0), f"{code}: candidato fuori estensione")
    by_catalog = catalog_candidates(catalog, lon, lat)
    require((code, province) in [row[:2] for row in by_catalog], f"{code}: comune o provincia assente")
    if check_gdal:
        geometry_check(tiles, by_catalog, by_point, code, reference, lon, lat)
    print(f"{code}: {entry['package']['size_bytes']} byte, SHA-256 {entry['package']['sha256']}, "
          f"{entry['layers']['particelle']} particelle, {entry['layers']['fogli']} fogli, {reference}")


def verify(output, manifest_url, extended, check_gdal):
    output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output, prefix=".verify-") as work:
        work = Path(work)
        manifest_path = work / "manifest.json"
        with urlopen(manifest_url, timeout=90) as response:
            manifest_path.write_bytes(response.read(32 * 1024 * 1024 + 1))
        require(manifest_path.stat().st_size <= 32 * 1024 * 1024, "Manifest troppo grande")
        manifest = json.loads(manifest_path.read_bytes())
        require(manifest["schema_version"] == 1 and manifest["bounds_crs"] == "OGC:CRS84", "Manifest incompatibile")
        print(f"Manifest {manifest['version']}, {manifest['generated_at']}")
        region = manifest["regions"]["lombardia"]
        catalog = region["catalog"]
        require(catalog["format"] == "sqlite-wkb-rtree-v1" and catalog["crs"] == "EPSG:4326", "Catalogo incompatibile")
        catalog_path = work / "catalogo" / "comuni-lombardia.sqlite"
        catalog_path.parent.mkdir()
        download_assets(catalog_path, catalog)
        print(f"Catalogo Lombardia: {catalog['size_bytes']} byte, SHA-256 {catalog['sha256']}")
        with sqlite_readonly(catalog_path) as db:
            check_integrity(db, catalog_path)
            count = db.execute("SELECT count(*) FROM municipalities").fetchone()[0]
            indexed = db.execute("SELECT count(*) FROM municipality_rtree").fetchone()[0]
            require(count == indexed == catalog["count"], "Copertura dell'indice dei comuni incompleta")
            for check in CHECKS if extended else CHECKS[:1]:
                area_code, municipality, *_ = check
                directory = work / municipality
                directory.mkdir()
                verify_municipality(directory, region["areas"][area_code]["municipalities"][municipality], check,
                                    db, check_gdal)
        for file in work.rglob("*"):
            if file.is_file():
                target = output / file.relative_to(work)
                target.parent.mkdir(parents=True, exist_ok=True)
                file.replace(target)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--manifest-url", default=MANIFEST_URL)
    parser.add_argument("--extended", action="store_true", help="Include Milano e Monza oltre a Bizzarone")
    parser.add_argument("--check-gdal", action="store_true", help="Verifica geometrie e decodifica tile con GDAL")
    args = parser.parse_args()
    verify(args.output, args.manifest_url, args.extended, args.check_gdal)


if __name__ == "__main__":
    main()
