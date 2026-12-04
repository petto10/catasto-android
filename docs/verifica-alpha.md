# Resoconto di verifica e roadmap

## File pubblicati

Le prove usano il manifest `catalogo-47217663338-1-1` e i relativi asset versionati. Il manifest pubblicato descrive 1.499 comuni, 11 aree, 8.768.620 elementi nel livello particelle e 34.891 fogli. L’area MI comprende le province MI e MB. I file e i risultati puntuali sono elencati nel [contratto dati](contratto-dati.md).

Su Linux sono stati verificati dimensioni, SHA-256, CRC ZIP, metadati, SQLite, indici R-Tree e lettura dei layer PMTiles con GDAL usando Bizzarone, Milano, Monza e l’indice GPS reale. Il trasporto Kotlin JVM ha ripreso l’asset di Bizzarone da 131.072 byte già acquisiti e ha scaricato Milano da zero. Entrambi gli archivi hanno superato la verifica SHA-256. L’estrazione stradale OpenFreeMap reale per Bizzarone ha prodotto 87 tasselli e un archivio PMTiles da 6.402.791 byte, leggibile da GDAL. [Manifest Catasto Data](https://github.com/petto10/catasto-data/releases/latest/download/manifest.json)

## Compilazione e verifiche su Android

La compilazione debug e Android Lint sono riusciti in locale e in GitHub Actions. I test JVM locali hanno verificato 19 casi, inclusa la prova di rete OpenFreeMap eseguita separatamente. L’APK universale di CI è firmato con certificato di debug e non include GeoPackage, indici GPS o PMTiles. Per installarlo, estrarre `app-debug.apk` dallo ZIP prodotto da GitHub Actions.

Gli ambienti di prova sono un emulatore locale Android 11 (API 30, x86_64, QEMU senza accelerazione hardware) e l’emulatore Android 15 (API 35, x86_64) della CI. Le coordinate inviate da un test al dispositivo virtuale servono a verificare il flusso software. La ricezione GNSS, i sensori e le prestazioni sul campo richiedono un dispositivo reale.

La prima prova Android ha rilevato che lo SQLite di sistema dell’emulatore API 30 era compilato senza R-Tree. La versione successiva usa SQLite incluso nell’app per interrogare gli indici GeoPackage e validare i file installati.

| Ambiente | Verifica eseguita |
| --- | --- |
| Android 11 (API 30), locale | Tre test sui dati pubblicati. Ricerca e confine condiviso a Bizzarone, più fid per un riferimento a Milano, Magasa, Valvestino, Lirio e comune adiacente mancante. |
| Android 15 (API 35), GitHub Actions | Tre test sui GeoPackage e sul catalogo. Download anonimo e installazione tramite WorkManager, ricerca, render vettoriale MapLibre e cancellazione selettiva usando Bizzarone e Milano. Due test Compose su avvio, ricerca e avviso GPS. |

La prima sessione Compose locale, con l’emulatore software in contesa con la compilazione, ha superato la navigazione e la ricerca e ha fallito l’asserzione iniziale dell’avviso per mancata acquisizione della gerarchia di test. Le due verifiche Compose sono riuscite su API 35. I due job del commit applicativo `1df1751` sono riusciti. [Esecuzione finale di GitHub Actions](https://github.com/petto10/catasto-android/actions/runs/47344753023)

Una prova locale dell’artefatto Vulkan ha completato il download e l’installazione di entrambi i comuni e ha rilevato un arresto al primo fotogramma sul dispositivo virtuale Android 11 senza accelerazione hardware. L’Alpha usa la variante ufficiale OpenGL di MapLibre Native 13.8.0. Le catture CI provengono dalla finestra Android dell’app, dopo la verifica di geometrie effettivamente renderizzate. [Variante OpenGL di MapLibre](https://central.sonatype.com/artifact/org.maplibre.gl/android-sdk-opengl/13.8.0)

### Prova stradale senza connessione

La [schermata di Bizzarone con la base stradale offline](screenshots/bizzarone-stradale-offline.png) proviene dall’emulatore Android 11, con rete Wi‑Fi e dati mobili disattivati e senza rete predefinita attiva. Le particelle provengono dal pacchetto installato dall’app. La base stradale è il PMTiles reale generato dal motore di download Kotlin su JVM e poi copiato nell’area privata del dispositivo virtuale. L’asserzione MapLibre ha verificato la presenza di geometrie catastali e stradali renderizzate. La prova copre il rendering Android senza Internet. Il trasferimento dei tasselli OpenFreeMap è stato verificato separatamente su JVM.

Con la rete ancora disattivata, il test ha atteso geometrie renderizzate del comune richiesto prima di acquisire la [mappa di Milano](screenshots/milano-catasto-offline.png). Su Bizzarone la ricerca nell’interfaccia ha trovato il riferimento `A898_000400.1`. L’app ha evidenziato la geometria e mostrato 491 m² di superficie geometrica e 113,6 m di perimetro nella [scheda della particella](screenshots/bizzarone-particella-offline.png). Le catture attestano contorni, selezione e scheda. La resa delle etichette numeriche sovrapposte sulla mappa OpenGL richiede una verifica dedicata.

Una lettura diagnostica su quell’emulatore software ha registrato **227.071 KiB di PSS** per il processo e **43 fotogrammi su 43 oltre la scadenza** nella finestra osservata. Il campione comprende avvio e transizioni della prova strumentale con QEMU software. Le misure di fluidità, memoria e consumi su telefoni reali restano da eseguire.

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
