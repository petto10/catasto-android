# Contratto dati

L’app scopre i dati tramite il [manifest pubblico di catasto-data](https://github.com/petto10/catasto-data/releases/latest/download/manifest.json). Il download anonimo usa gli asset delle GitHub Releases. La prima verifica è stata eseguita sul [catalogo `catalogo-47217663338-1-1`](https://github.com/petto10/catasto-data/releases/tag/catalogo-47217663338-1-1), generato il 4 dicembre 2026 alle 03:00 UTC. Il contratto del produttore è documentato insieme alla pipeline. [Architettura di catasto-data](https://github.com/petto10/catasto-data/blob/94a468186db238d709df0cc8f74acf3a42064fcf/docs/architettura.md)

## Catalogo e unità di download

- Il manifest pubblicato ha `schema_version: 1` e `bounds_crs: OGC:CRS84`. Le estensioni `bbox` sono ordinate `[ovest, sud, est, nord]` in gradi.
- Il percorso `regions[regione].areas[area].municipalities[codice]` individua un pacchetto comunale. L’edizione verificata contiene la Lombardia, 11 aree e 1.499 comuni catastali. L’area `MI` ha 188 comuni catastali e include sia `province_code: MI` sia `province_code: MB`. Il comune di Monza appartiene quindi all’area di download `MI`.
- `package.size_bytes` è il peso scaricabile. `size_bytes` alla radice del comune è invece un oggetto con i pesi di GeoPackage e PMTiles estratti. `package.assets` è una lista ordinata di parti, ciascuna con URL, peso e SHA-256. Si verificano singole parti e archivio completo. Un download per regione o area può usare i pacchetti comunali, quindi offre la stessa granularità di installazione anche dove `aggregate` è assente. Solo CR, LC e LO hanno un aggregato nell’edizione verificata.
- La versione `package.version` è la chiave per confrontare installato e disponibile. `package.built_at` indica quando la pipeline ha costruito il pacchetto. `source.last_modified` è la data HTTP della fornitura regionale e vale il 23 settembre 2026 per l’edizione verificata. `generated_at` indica la generazione del manifest. Un pacchetto riusato può avere una data di costruzione antecedente all’ultimo manifest.
- `regions[regione].catalog` è un asset separato con URL, versione, peso e SHA-256 propri. Il formato pubblicato è `sqlite-wkb-rtree-v1` e usa EPSG:4326. La tabella `municipalities` contiene WKB e identificativi catastali e amministrativi Istat. L’indice `municipality_rtree` seleziona i candidati prima del test sulle geometrie. Questa banca dati consente di proporre il download del comune senza che la sua cartografia catastale sia già installata.

Il catalogo Istat ha tre codici senza pacchetto sotto lo stesso codice nel manifest verificato. Magasa (`E800`) e Valvestino (`L468`) sono in Lombardia e ricadono nella competenza catastale della Provincia autonoma di Trento. Per l’ex comune di Lirio il catalogo conserva `cadastral_code: E608` e indica Montalto Pavese come amministrazione corrente (`admin_cadastral_code: F417`). Nel punto di prova `[9.257050679110513, 44.99784286176123]` il catalogo individua Lirio, mentre il GeoPackage pubblicato sotto `F417` restituisce `F417C000200.STRADA055`. Il collegamento amministrativo può suggerire il pacchetto disponibile. L’identificazione della particella richiede comunque la verifica della geometria di quel pacchetto. [Competenza catastale di Trento](https://www.tpos.provincia.tn.it/sbc/Account/ReadTermsOfUse#page=5)

## Contenuto del pacchetto

Lo ZIP verificato contiene quattro file alla radice.

| File | Impiego |
| --- | --- |
| `catasto.gpkg` | GeoPackage SQLite in sola lettura per ricerca, geometria e calcoli |
| `catasto.pmtiles` | PMTiles v3 con tile vettoriali MVT per la visualizzazione offline |
| `pacchetto.json` | Regione, area, comune, estensione, CRS, metadati della fonte, dimensioni, conteggi e licenza |
| `DATA-LICENSE.md` | Attribuzione, licenza e descrizione delle modifiche apportate ai dati |

Il GeoPackage dichiarato dalla pubblicazione usa il CRS geografico RDN2008, EPSG:6706. Le geometrie memorizzano X = longitudine e Y = latitudine. Le colonne `gpkg_geometry_columns` e `gpkg_spatial_ref_sys` consentono di riconoscere il CRS per livello. Le geometrie iniziano con l’header GeoPackage e proseguono in WKB. È possibile trovare poligoni, multipoligoni e fori. La query spaziale usa `rtree_particelle_geom` o `rtree_fogli_geom` per ricavare i candidati e la geometria associata per il test finale. Una posizione al confine può ricadere in più geometrie. Anche i poligoni di comuni vicini o non installati possono incidere sul risultato.

La ricerca usa `catasto_comune`, `catasto_sezione`, `catasto_foglio` e `catasto_particella`. La sezione assente è la stringa vuota, il foglio è numerico e la particella è testo. Si rimuovono gli zeri iniziali dalle particelle interamente numeriche. I riferimenti possono contenere frazioni, spazi e valori alfanumerici come `H`. Allegato e sviluppo distinguono fogli con lo stesso numero. Si visualizza il riferimento originale `NATIONALCADASTRALREFERENCE` e si usa `fid` per puntare alla riga nella stessa versione del GeoPackage. Lo stesso riferimento può essere associato a più geometrie.

MapLibre Native per Android supporta la sorgente vettoriale locale `pmtiles://file:///percorso/catasto.pmtiles` dalla versione 11.7.0. I livelli sorgente sono `fogli` dallo zoom 12 e `particelle` dallo zoom 13, con tile fino allo zoom 16. Le tile sono tagliate e semplificate per il rendering. Calcolo, esportazione e selezione di precisione usano il GeoPackage. [Esempio PMTiles di MapLibre Android](https://maplibre.org/maplibre-native/android/examples/data/PMTiles/)

## Verifica su asset pubblici

Il 4 dicembre 2026 sono stati scaricati il manifest, il catalogo Istat della Lombardia e i tre pacchetti seguenti. Il catalogo occupa 1.970.176 byte e contiene 1.502 geometrie comunali. Sono risultati coerenti dimensioni, SHA-256, CRC ZIP, metadati del pacchetto, integrità SQLite e conteggi R-Tree. Con GDAL 3.10.3 è stato verificato che ciascun PMTiles contenga tile decodificabili dei due livelli e che i riferimenti catastali coincidano con i poligoni contenenti i punti di prova.

Su Bizzarone la richiesta HTTP per i byte da 1024 a 2047 ha restituito `206 Partial Content` con `Content-Range: bytes 1024-2047/719579`. SQLite ha usato l’indice `particelle_lookup` nella ricerca per identificativi e l’indice virtuale R-Tree nella ricerca per estensione.

| Comune | Area / provincia | ZIP (byte) | Particelle | Fogli | Punto di prova (lon, lat) | Riferimento |
| --- | --- | ---: | ---: | ---: | --- | --- |
| Bizzarone (A898) | CO / CO | 719.579 | 1.760 | 6 | 8.940744843221141, 45.835586 | `A898_000400.1` |
| Milano (F205) | MI / MI | 61.834.912 | 131.674 | 706 | 9.191, 45.4641 | `F205_039000.H` |
| Monza (F704) | MI / MB | 11.389.322 | 25.454 | 121 | 9.275, 45.583 | `F704_005600.417` |

```bash
python3 scripts/verify_release.py --output /tmp/catasto-verifica
/usr/bin/python3 scripts/verify_release.py --output /tmp/catasto-verifica --extended --check-gdal
```

Il primo comando usa la libreria standard di Python e verifica Bizzarone e il catalogo. Il secondo aggiunge Milano e Monza e richiede i binding Python di GDAL con driver PMTiles. Per ripetere la verifica sull’edizione citata, passare a `--manifest-url` l’URL del suo asset `manifest.json`. I test dei punti usano riferimenti reali che possono cambiare con una nuova fornitura. La verifica GDAL considera l’equivalenza pratica tra WGS 84 e RDN2008 per i punti di prova. Il confronto con PROJ/GDAL ha restituito le stesse coordinate numeriche per quei punti.

Un controllo aggiuntivo ha verificato ZIP, conteggi, PMTiles e riscontro tra ricerca e punto interno su Montemezzo (`F564_0918A0.10`), Magnacavallo (`E818_003100.1`), Cecima (`C414_000100.1`) e Palestro (`G275_000300.1`). Il punto `[8.937802605046762, 45.829196960061125]` ricade invece in entrambe le geometrie Istat di Bizzarone e Valmorea e nel poligono catastale `L640B090200.1167` di Valmorea. È un caso reale in cui la disponibilità della cartografia dei comuni adiacenti può cambiare l’esito.

## Copertura, accuratezza e attribuzione

La copertura disponibile dipende dalle pubblicazioni di catasto-data. I confini Istat sono generalizzati e possono divergere dai limiti catastali. I poligoni della fonte possono essere invalidi e il manifest conta le occorrenze. L’archivio verificato di Monza, per esempio, ne segnala una. La selezione catastale da GPS dipende anche dalla precisione del rilevamento, dalla disponibilità dei comuni vicini e dal riferimento geodetico. Superfici, perimetri e misure sulla mappa sono stime geometriche e GPS. L’app è indipendente e le misure non sostituiscono un rilievo professionale.

**Cartografia catastale © Agenzia delle Entrate, CC BY 4.0. Elaborazione catasto-data.** Il produttore ha estratto e convertito il GML, aggiunto gli indici e riproiettato e generalizzato le tile. Il catalogo dei comuni deriva dai **Confini delle unità amministrative a fini statistici e dall’Elenco dei comuni italiani di Istat, CC BY 4.0**, con selezione regionale, collegamento dei codici, riproiezione e indicizzazione. [Attribuzioni del produttore](https://github.com/petto10/catasto-data/blob/94a468186db238d709df0cc8f74acf3a42064fcf/DATA-LICENSE.md) · [Note legali Istat](https://www.istat.it/note-legali/) · [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)

## Basi cartografiche e rete

La base stradale usa OpenFreeMap, © OpenMapTiles e © OpenStreetMap contributors. I download offline dal servizio pubblico devono essere avviati dall’utente e possono contenere fino a 3.000 tile e 50 MB ciascuno, con un massimo di quattro richieste parallele e uno User-Agent univoco. I log di errore del fornitore possono contenere indirizzo IP e URL richiesto. [Attribuzione OpenFreeMap](https://openfreemap.org/) · [Termini](https://openfreemap.org/tos/) · [Informativa privacy](https://openfreemap.org/privacy/)

La base satellitare usa il mosaico EOxCloudless 2016, prodotto da EOX IT Services GmbH a partire da dati Copernicus Sentinel modificati del 2016 e 2017, in CC BY 4.0. Il servizio pubblico è soggetto a uso ragionevole e non offre garanzie di disponibilità. [EOX::Maps](https://maps.eox.at/) · [Licenza e attribuzione](https://cloudless.eox.at/license-non-commercial) · [Condizioni del servizio](https://cloudless.eox.at/documentation/faq)

Le richieste di tile online identificano l’area inquadrata. Il fornitore può quindi inferire una zona approssimativa quando la mappa è centrata sulla posizione GPS. Il confronto tra posizione e particelle avviene sul dispositivo. I servizi di navigazione esterni ricevono la destinazione quando l’utente sceglie di aprirla.
