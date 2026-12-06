# Catasto Italia

App Android nativa per consultare la cartografia catastale italiana, a partire dalla Lombardia. La versione Alpha scarica i pacchetti pubblici di [Catasto Data](https://github.com/petto10/catasto-data) su richiesta. L’APK contiene il codice e le risorse dell’interfaccia. Le geometrie catastali e le mappe stradali offline vengono salvate nello spazio privato dell’app.

**Catasto Italia è un’app non ufficiale.** Le stime GPS e le misure geometriche sono indicative e non sostituiscono un rilievo professionale. La superficie mostrata è calcolata dalla geometria pubblicata. L’app non accede alle superfici censuarie, alle visure o ai dati dei proprietari.

Le condizioni d’uso, l’informativa privacy e le avvertenze sono consultabili anche dall’app. [Condizioni d’uso](TERMS_OF_USE.md) · [Informativa privacy](PRIVACY.md) · [Avvertenze](DISCLAIMER.md) · [Punti legali da verificare](docs/verifica-legale.md)

## Avvio

1. Apri **Mappe offline** e scegli un comune, un’area o una regione. Milano e Monza e Brianza appartengono all’area **MI**.
2. Scarica anche l’indice GPS regionale per identificare il comune prima del download delle particelle e gestire le posizioni vicino al confine tra due comuni.
3. Cerca per foglio o particella, oppure ingrandisci la mappa e tocca un confine o una particella. Il pulsante di posizione richiede il permesso Android per il GPS preciso.
4. Per salvare una base stradale, centra la mappa sulla zona desiderata e apri il selettore dei livelli. L’archivio della zona catastale si scarica separatamente.

## Archivio, foto e relazioni

Da una scheda catastale puoi salvare il mappale nell’archivio oppure aggiungerlo a un sopralluogo. Prima di salvare, controlla il punto dell’operatore, l’età e la qualità della lettura GPS. Puoi acquisire per altri 20 secondi o confermare il salvataggio manuale. L’archivio conserva una copia locale delle geometrie e della versione cartografica associata, così resta consultabile dopo la rimozione delle mappe.

**Salva mappale con foto** mostra il riferimento prima di aprire la fotocamera e chiede conferma esplicita se il GPS mostra incertezza. Il riferimento del rilievo rimane bloccato durante lo scatto. La scheda fotografica permette di condividere separatamente l’originale e la copia con i dati impressi.

Il PDF A4 si genera senza Internet da un mappale o da un sopralluogo. Configura i valori predefiniti in **Impostazioni → Report PDF**, quindi personalizza ogni relazione quando la esporti. Una relazione usa l’estratto vettoriale catastale, la posizione registrata, la scala, l’orientamento e le note disponibili. [Changelog](CHANGELOG.md) · [Verifiche della 0.2.2](docs/verifica-v0.2.2.md) · [Firma e pubblicazione](docs/firma-release.md)

## Compilazione

Sono necessari JDK 17 e Android SDK 36. Il wrapper usa Gradle 8.13 con checksum bloccato. L’app supporta Android 8.0 o successivo. Puoi aprire il progetto in Android Studio o compilare dal terminale.

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
./gradlew connectedDebugAndroidTest
```

L’APK debug si trova in `app/build/outputs/apk/debug/app-debug.apk`. La CI pubblica gli APK e i risultati come artefatti della singola esecuzione. Per una distribuzione Play Store, configurare un application ID definitivo se quello attuale non è disponibile, una chiave separata, un Android App Bundle firmato e la scheda Sicurezza dei dati. La build debug utilizza la firma di sviluppo.

## Moduli

| Modulo | Responsabilità |
| --- | --- |
| `app` | Compose e Material 3, ciclo di vita del GPS, stato UI, preferiti, strumenti ed esportazione |
| `map` | Renderer MapLibre Native, font e stili, basi e livelli PMTiles offline |
| `cadastre` | GeoPackage, interrogazioni SQLite e R-Tree, CRS, geometrie e stima GPS |
| `packages` | Manifest, WorkManager, cartografia locale e installazione verificata |
| `survey` | Archivio SQLite di mappali, sopralluoghi e fotografie, riferimenti immutabili |
| `photo` | Fotocamera delegata, originale, EXIF e composizione della didascalia |
| `report` | Relazioni A4, estratti vettoriali, impaginazione e QR locali |

## Dati e licenze

- Cartografia catastale © Agenzia delle Entrate, CC BY 4.0. Elaborazione e distribuzione dei pacchetti a cura di Catasto Data. [Fonte e attribuzioni](https://github.com/petto10/catasto-data/blob/main/DATA-LICENSE.md)
- Indice GPS regionale da Istat, CC BY 4.0. I confini amministrativi generalizzati possono differire dai confini catastali. [Licenza Istat](https://www.istat.it/note-legali/)
- Base stradale OpenFreeMap © OpenMapTiles, dati © OpenStreetMap contributors. I download locali si applicano ai tasselli disponibili per l’area scelta, entro i limiti del servizio. [Condizioni OpenFreeMap](https://openfreemap.org/tos/), [licenza OpenStreetMap](https://www.openstreetmap.org/copyright)
- Ortofoto online del volo 2024 per la Lombardia e le altre aree rilevate, MASAF / AGEA, CC BY 4.0. [Copertura, licenza e servizio](docs/base-satellitare.md)

Il [contratto dati](docs/contratto-dati.md), le [note su riservatezza e limiti](docs/privacy-e-limiti.md) e i [criteri di verifica della 0.2](docs/verifica-v0.2.md) documentano il comportamento della versione Alpha. Il [resoconto della base 0.1](docs/verifica-alpha.md) conserva le prove precedenti.
