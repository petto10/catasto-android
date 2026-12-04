# Resoconto di verifica e roadmap

## File pubblicati

Le prove usano il manifest `catalogo-47217663338-1-1` e i relativi asset versionati. Il manifest pubblicato descrive 1.499 comuni, 11 aree, 8.768.620 elementi nel livello particelle e 34.891 fogli. L’area MI comprende le province MI e MB. I file e i risultati puntuali sono elencati nel [contratto dati](contratto-dati.md).

Su Linux sono stati verificati dimensioni, SHA-256, CRC ZIP, metadati, SQLite, indici R-Tree e lettura dei layer PMTiles con GDAL usando Bizzarone, Milano, Monza e l’indice GPS reale. Il trasporto Kotlin JVM ha ripreso l’asset di Bizzarone da 131.072 byte già acquisiti e ha scaricato Milano da zero. Entrambi gli archivi hanno superato la verifica SHA-256. L’estrazione stradale OpenFreeMap reale per Bizzarone ha prodotto 87 tasselli e un archivio PMTiles da 6.402.791 byte, leggibile da GDAL. [Manifest Catasto Data](https://github.com/petto10/catasto-data/releases/latest/download/manifest.json)

## Verifica Android

Gli ambienti di prova sono un emulatore locale Android 11 (API 30, x86_64, QEMU senza accelerazione hardware) e l’emulatore Android 15 (API 35, x86_64) della CI. Le coordinate inviate da un test al dispositivo virtuale servono a verificare il flusso software. La ricezione GNSS, i sensori e le prestazioni sul campo richiedono un dispositivo reale.

La prima prova Android ha rilevato che lo SQLite di sistema dell’emulatore API 30 era compilato senza R-Tree. La versione successiva usa SQLite incluso nell’app per interrogare gli indici GeoPackage e validare i file installati.

## Roadmap e criteri di collaudo

| Area | Alpha e collaudo successivo |
| --- | --- |
| Mappa e ricerca | PMTiles nativi, consultazione locale, ricerca per comune, sezione, foglio, allegato, sviluppo e particella, selezione a tocco ed evidenziazione. La validazione su dispositivi prevede schermi piccoli, tablet, grandi quantità di comuni installati e sessioni prolungate. |
| GPS e confini | Elaborazione locale, cerchio di precisione, stima a tre stati, elenco dei mappali compatibili, rilevazione di 20 secondi e copertura dei comuni adiacenti. Per il collaudo sul campo servono percorsi ripetuti su confini noti, condizioni GNSS diverse, cambi particella, vibrazione e orientamento. |
| Dati e aggiornamenti | Catalogo autonomo, scaricamento selettivo e integrazione WorkManager. Restano da collaudare un cambio reale di `package.version`, perdita di corrente durante l’installazione, sospensione e ripresa sotto pressione di spazio, aggiornamenti periodici sotto Wi‑Fi e archivi multipart di più gigabyte. |
| Strumenti | Misure indicative, preferiti, esportazione KML, GPX e GeoJSON e apertura della destinazione in altre app. Estendere il collaudo di compatibilità con applicazioni GIS e navigatori. |
| Basi | Stradale OpenFreeMap, satellite EOX e sola cartografia catastale. La base stradale scaricabile copre un riquadro alla volta. Valutare più riquadri offline e aggiornare le condizioni dei fornitori prima della pubblicazione. |
| Distribuzione e copertura | Validare firma di pubblicazione, target API, scheda Sicurezza dei dati, policy posizione, accessibilità e AAB sul canale di test Play Store. L’ampliamento territoriale segue le nuove regioni pubblicate da Catasto Data e richiede una verifica dei CRS e della copertura per regione. |

I limiti operativi, le licenze e le informazioni trasmesse ai fornitori sono descritti nelle [note di privacy](privacy-e-limiti.md).
