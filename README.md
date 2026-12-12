# Catasto Italia

App Android nativa per consultare la cartografia catastale italiana e documentare sopralluoghi, a partire dalla Lombardia. La beta scarica i pacchetti pubblici di Catasto Data su richiesta e conserva geometrie e mappe stradali offline nello spazio privato dell’app. [Catasto Data](https://github.com/petto10/catasto-data) · [Versioni dell’app](https://github.com/petto10/catasto-android/releases)

**Catasto Italia è un’app non ufficiale.** Le stime GPS e le misure geometriche sono indicative e non sostituiscono un rilievo professionale. La superficie mostrata è calcolata dalla geometria pubblicata. L’app non accede alle superfici censuarie, alle visure o ai dati dei proprietari.

Le condizioni d’uso, l’informativa privacy e le avvertenze sono consultabili anche dall’app. [Condizioni d’uso](TERMS_OF_USE.md) · [Informativa privacy](PRIVACY.md) · [Avvertenze](DISCLAIMER.md) · [Punti legali da verificare](docs/verifica-legale.md)

## Avvio

1. Apri **Mappe offline** e scegli un comune, un’area o una regione. Milano e Monza e Brianza appartengono all’area **MI**.
2. Scarica anche l’indice GPS regionale per identificare il comune prima del download delle particelle e gestire le posizioni vicino al confine tra due comuni.
3. Cerca per foglio o particella, oppure ingrandisci la mappa e tocca un confine o una particella. Il pulsante di posizione richiede il permesso Android per il GPS preciso.
4. Per salvare una base stradale, centra la mappa sulla zona desiderata e apri il selettore dei livelli. L’archivio della zona catastale si scarica separatamente.

## Archivio, foto e relazioni

Da una scheda catastale puoi salvare il mappale nell’archivio oppure aggiungerlo a un sopralluogo. Prima di salvare, controlla il punto dell’operatore, l’età e la qualità della lettura GPS. Puoi avviare una nuova acquisizione o confermare il salvataggio manuale senza GPS. L’archivio conserva una copia locale delle geometrie e della versione cartografica associata, così resta consultabile dopo la rimozione delle mappe.

Avvia un sopralluogo per tenere a vista il tempo e il mappale confermato. Se la posizione è sufficientemente stabile, l’app può proporti un nuovo mappale da confermare. Puoi mettere in pausa il sopralluogo e riprenderlo in seguito.

**Salva mappale con foto** mostra il riferimento prima di aprire la fotocamera e chiede conferma esplicita se il GPS mostra incertezza. La scheda distingue il mappale bloccato, la posizione dell’operatore rilevata dall’app e l’eventuale posizione presente nei metadati dello scatto. Le foto restano collegate al rilievo originario e possono essere descritte, riordinate e condivise come originali o copie con i dati impressi. Le rettifiche di mappale sono conservate nella scheda della foto.

PDF A4 e Word DOCX si generano senza Internet da un mappale o da un sopralluogo. Puoi includere l’inquadramento cartografico, gli estratti per mappale e le foto numerate, con una o due foto per riga oppure una foto per pagina. Configura i valori predefiniti in **Impostazioni → Report PDF e Word** e personalizza ogni esportazione. Il profilo operatore è facoltativo. I sopralluoghi possono conservare una copia del profilo e una categoria e si possono esportare come ZIP scegliendo i materiali da condividere.

## GNSS, aggiornamenti e backup

Nella rilevazione scegli tra 20, 60 e 120 secondi. **Stato GNSS** mostra satelliti visibili o usati, costellazioni e frequenze quando Android le espone. Il controllo degli aggiornamenti dell’app è separato dagli aggiornamenti cartografici. I backup possono contenere dati personali e si salvano in una destinazione scelta dall’utente. [Aggiornamenti](docs/aggiornamenti-app.md) · [Formato del backup](docs/formato-backup.md) · [Changelog](CHANGELOG.md) · [Verifiche della 0.5](docs/verifica-v0.5.md) · [Firma e pubblicazione](docs/firma-release.md)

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

Il contratto dati e le note sulla riservatezza documentano cartografia e posizione. Sono disponibili anche le prove delle versioni precedenti. [Contratto dati](docs/contratto-dati.md) · [Riservatezza e limiti](docs/privacy-e-limiti.md) · [Verifiche della 0.3](docs/verifica-v0.3.md) · [Verifiche della 0.2.2](docs/verifica-v0.2.2.md) · [Verifiche della 0.1](docs/verifica-alpha.md)
