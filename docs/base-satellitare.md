# Ortofoto AGEA 2024

L’opzione **Ortofoto AGEA** usa il mosaico aereo del volo 2024 del Geoportale nazionale AGEA. Comprende la Lombardia e le altre aree elencate nella scheda della fornitura. La risoluzione di acquisizione dichiarata è 20 cm per pixel. La risoluzione effettiva delle tessere raggiunge circa 42 cm per pixel in Lombardia allo zoom 18. Oltre lo zoom 18 MapLibre ingrandisce la tessera disponibile. [Metadato RNDT del volo 2024](https://geodati.gov.it/geoportal-catalog/rest/metadata/item/agea%3AOI%3AORTOIMMAGINI%3Am005%2B-%2B%2B-%2B2026-09-25%2B13%3A30%3A51/html) · [Servizio WMTS e matrici](https://geoportale.agea.gov.it/image/rest/services/AgEA/Ortofoto_AgEA_2024/ImageServer/WMTS?service=WMTS&request=GetCapabilities&version=1.0.0)

La scheda RNDT identifica il volo come dato pubblico, applica la CC BY 4.0 e indica espressamente la risorsa WMTS nazionale. AGEA conferma la stessa licenza per le ortofoto GeoTIFF scaricabili dal proprio portale. Catasto Italia attribuisce le immagini a MASAF e AGEA. La convenzione regionale riguarda la distribuzione separata delle copie digitali tramite Regione Lombardia. [Metadato RNDT e licenza](https://geodati.gov.it/geoportal-catalog/rest/metadata/item/agea%3AOI%3AORTOIMMAGINI%3Am005%2B-%2B%2B-%2B2026-09-25%2B13%3A30%3A51/html) · [Note legali AGEA](https://geoportale.agea.gov.it/legal-notes) · [Distribuzione Regione Lombardia](https://www.geoportale.regione.lombardia.it/consultazione-e-distribuzione) · [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)

L’app richiede in HTTPS le tessere visibili e usa la cache HTTP ordinaria del motore di mappa. La durata di cache osservata è 12 ore. Per il WMTS pubblico non sono pubblicati limiti di servizio specifici per il prelievo in massa o garanzie di disponibilità. Il download intenzionale di riquadri offline resta riservato alla base stradale. Fuori copertura o con immagini indisponibili, la base ha uno sfondo neutro e i confini catastali installati restano consultabili. In **Livelli cartografici** puoi regolare separatamente l’opacità delle ortofoto e dei confini, oppure scegliere **Stradale** o **Solo catasto**. [Informativa AGEA](https://geoportale.agea.gov.it/privacy-cookie)

## Prova del servizio pubblico

Il 5 dicembre 2026 la richiesta GetCapabilities ha restituito HTTP 200. La matrice usata è `GoogleMapsCompatible` in EPSG:3857, con tessere da 256 × 256 pixel e livelli da 0 a 18. L’ordine nel percorso del servizio è zoom, riga, colonna. Il formato WMTS `image/jpgpng` può restituire JPEG opachi o PNG con trasparenza.

| Luogo | Richiesta a zoom 18 (colonna, riga) | Risposta |
| --- | --- | --- |
| Bizzarone | 137582, 93432 | HTTP 200, JPEG di 15.183 byte |
| Milano | 137764, 93819 | HTTP 200, JPEG di 14.641 byte |
| Monza | 137825, 93696 | HTTP 200, JPEG di 15.246 byte |
| Cecima | 137661, 94453 | HTTP 200, JPEG di 8.765 byte |
| Roma, punto fuori dal volo 2024 | 140171, 97407 | HTTP 200, PNG interamente trasparente |

Sono state lette immagini reali anche a zoom 4, 5, 14 e 17 in corrispondenza di Bizzarone. La richiesta allo zoom 19 ha risposto HTTP 400. La prova verifica questi punti e la configurazione della matrice. L’estensione indicata da WMTS è il rettangolo d’inviluppo dell’insieme delle riprese e può comprendere zone senza immagini. [GetCapabilities AGEA](https://geoportale.agea.gov.it/image/rest/services/AgEA/Ortofoto_AgEA_2024/ImageServer/WMTS?service=WMTS&request=GetCapabilities&version=1.0.0)

## Altre fonti considerate

EOxCloudless 2016, la base precedente, offre copertura globale a circa 10 m per pixel e una licenza CC BY 4.0. I mosaici EOX dal 2018 hanno condizioni non commerciali per il servizio pubblico standard. Il Geoportale della Lombardia rende consultabile una propria distribuzione 2024 con vincoli diversi, mentre il WMTS nazionale è espressamente collegato al dato CC BY 4.0. [Condizioni EOX](https://cloudless.eox.at/documentation/faq) · [Distribuzione Regione Lombardia](https://www.geoportale.regione.lombardia.it/consultazione-e-distribuzione)
