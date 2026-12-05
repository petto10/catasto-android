# Verifiche per Catasto Italia v0.2.0-alpha01

Il ramo mantiene l’application ID `it.catastoitalia.app`. La pipeline prova un aggiornamento dal codice della 0.1.0-alpha01 con una chiave temporanea di test che firma entrambe le versioni. Il test di aggiornamento esercita l’installazione di dati reali, i preferiti e le impostazioni e verifica la lettura locale dopo l’aggiornamento. Il certificato del test è distinto da quello persistente di distribuzione. Gli APK debug firmati da certificati diversi richiedono una migrazione manuale, soggetta alle regole di Android.

| Area | Cosa verificare |
| --- | --- |
| GPS e confini | I test usano coordinate note nei dati reali di Bizzarone e Milano. Rilevazione GNSS, bussola, vibrazione, cambi di mappale e consumo energetico richiedono prove sul campo su dispositivi fisici. |
| Fotocamera | I test di integrazione controllano la conservazione separata e il trattamento dei metadati. Prima della distribuzione ampia servono prove su più app fotocamera, cambio di posizione durante lo scatto, rotazione, interruzione del processo, immagini grandi ed EXIF GPS. |
| Archivio e PDF | Controllare leggibilità delle relazioni A4 su stampa, QR, intestazioni lunghe, numerazione, spazio firma, raccolte grandi e compatibilità di condivisione con le app installate. L’estratto vettoriale è indicativo. |
| Compatibilità dati | Verificare aggiornamenti reali quando Catasto Data pubblicherà una nuova versione del pacchetto, ripresa sotto pressione di spazio, rollback e pacchetti multipart reali. Il test multipart locale usa parti ricavate da uno ZIP autentico e il digest ufficiale dell’intero archivio. |
| Rendering | La dimensione, il contrasto e la priorità delle etichette sono stati adeguati. La resa delle etichette in MapLibre OpenGL può variare negli emulatori. Misurare fluidità, RAM, consumo e leggibilità su più dispositivi fisici. [Issue MapLibre sulle etichette nell’emulatore](https://github.com/maplibre/maplibre-native/issues/3648) |
| Satellite | Conservata la fonte EOX 2016. I termini e la copertura delle fonti più recenti sono valutati a parte. [Valutazione delle basi](base-satellitare.md) |
| Release | Il workflow di firma controlla il commit già verificato e il certificato persistente configurato dal titolare del repository. L’asset firmato e il suo checksum sono prodotti solo dopo questi controlli. [Procedura di firma](firma-release.md) |

I risultati effettivi e gli artefatti sono collegati nella pull request della v0.2.0-alpha01.
