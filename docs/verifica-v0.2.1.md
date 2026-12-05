# Verifiche per Catasto Italia v0.2.1-alpha01

La versione usa `it.catastoitalia.app` e `versionCode 3`. L’APK di prova della CI ha firma di sviluppo. Per la distribuzione futura è previsto il workflow con la chiave persistente del titolare. [Procedura di firma](firma-release.md)

## Arresti durante la navigazione

La 0.2.0 ricreava `MapView` al passaggio da una scheda all’altra. Nella stessa sessione, il cambio dei pacchetti visibili richiamava `setStyle`, che invalida immediatamente lo stile precedente. Effetti indipendenti potevano ancora usare quel riferimento per aggiornare GPS, selezione o livelli. MapLibre 13.8.0 rifiuta l’accesso a uno stile invalidato con `IllegalStateException`. La sequenza spiega un percorso possibile del crash. Per attribuirle un arresto avvenuto sullo smartphone occorrono i dati diagnostici di quel dispositivo. [Sostituzione dello stile in MapLibre](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/platform/android/MapLibreAndroid/src/main/java/org/maplibre/android/maps/MapLibreMap.java#L1140-L1177) · [Controllo dello stato dello stile](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/platform/android/MapLibreAndroid/src/main/java/org/maplibre/android/maps/Style.java#L744-L835)

La 0.2.1 mantiene una sola vista cartografica nell’attività. Quando la scheda è nascosta o l’attività si ferma, MapLibre sospende il thread OpenGL. Durante la pausa l’app sospende gli aggiornamenti. Gli aggiornamenti della mappa avvengono sul thread UI e usano lo stile corrente. Il cambio di inquadratura aggiorna per differenza i livelli PMTiles e le relative sorgenti. La sostituzione dello stile resta riservata ai cambi di base o di configurazione che la richiedono.

## Diagnostica e prove sul campo

La sezione **Impostazioni → Diagnostica** consente di consultare, esportare o cancellare il registro locale. Registra gli arresti Java/Kotlin e, da Android 11, gli eventi del processo che Android rende disponibili, compresi quelli nativi. Esclude messaggi delle eccezioni, file, coordinate e tracce grezze. L’esportazione richiede la scelta esplicita di una destinazione. [Riservatezza](privacy-e-limiti.md)

Su dispositivi fisici restano da misurare fluidità e memoria durante panning e zoom prolungati, riapertura dal multitasking, variazioni del segnale GNSS indoor e outdoor, comportamento della fotocamera e consumo batteria. Le prove su emulatore possono esercitare la sequenza di lifecycle e i dati catastali reali, mentre prestazioni del driver grafico e qualità del GNSS dipendono dal dispositivo.

## Dati, aggiornamento e grafica

- La verifica dell’aggiornamento prepara in 0.2.0 dati catastali reali, preferiti, impostazioni, un sopralluogo annotato, la coppia di file foto e un PDF esportato. Dopo `adb install -r`, riapre in 0.2.1 archivio e PDF, verifica i file con SHA-256 e interroga la cartografia senza rete. Usa lo stesso certificato di prova per entrambe le versioni e un JPEG tecnico per la pipeline fotografica.
- Le ortofoto AGEA 2024 usano l’endpoint WMTS ufficiale. La disponibilità dipende dalla copertura e dalla rete. Il servizio non entra nei pacchetti per la consultazione offline. [Fonte, licenza e coordinate dei tile](base-satellitare.md)
- Le risorse dell’icona derivano dal PNG approvato. È stato rimosso solo lo sfondo bianco esterno prima di ricavare le risorse con diverse densità, le maschere adattive e la variante monocromatica. Il logo al centro rientra nell’area delle maschere usate nel controllo grafico. [Icona Play Store a 512 × 512](play-store/icona-512.png)
