# Verifiche di Catasto Italia v0.5.0-beta.1

La versione usa il tag `v0.5.0-beta.1`, l’identificativo `it.catastoitalia.app` e `versionCode 6`. Le verifiche su `main` pubblicano rapporti di test, screenshot e documenti prodotti dall’emulatore. Gli APK della distribuzione GitHub sono verificati nel workflow di firma con il certificato permanente. [Verifica Android su main](https://github.com/petto10/catasto-android/actions/workflows/android.yml?query=branch%3Amain) · [Firma](firma-release.md)

## Aggiornamento dalla 0.3

L’emulatore parte dal codice esatto della `v0.3.0-beta.1` pubblicata. Il suo parser controlla il contrassegno pre-release, il codice 6, il nome e le dimensioni dell’APK candidato. Le note usano lo stesso formato della release GitHub. La prova installa poi il candidato con `adb install -r` sullo stesso emulatore, a rete disattivata, usando un certificato di collaudo comune alle due build. [Baseline GitHub](https://github.com/petto10/catasto-android/releases/tag/v0.3.0-beta.1)

Il test controlla la ricerca in Bizzarone, la persistenza del catalogo GPS lombardo, i preferiti, le opzioni della mappa e degli aggiornamenti, profilo, categoria, documenti PDF e Word e logo. Verifica le coordinate originarie delle fotografie e dello scatto, quando registrate, oltre all’assenza del nuovo campo posizione operatore nelle fotografie storiche. Dopo il riavvio controlla il riuso del logo e dell’accettazione locale delle condizioni 2.0.

## Sopralluogo e fotografie

La prova strumentale usa Bizzarone per aprire un sopralluogo sulla mappa, sospenderlo e riprenderlo. Controlla che il livello cartografico contenga il punto EXIF quando presente, la posizione pre-scatto quando manca l’EXIF e nessun punto per le foto prive di entrambe le letture. I test su letture GNSS controllate coprono la permanenza nella stessa particella, il cambio stabile, i campioni ripetuti e l’incertezza in prossimità dei confini.

I report di collaudo contengono tre mappali reali e due immagini di prova per ciascuno. I test verificano le sezioni, l’impaginazione PDF e il contenuto modificabile nel DOCX. La prova backup ripristina sia uno snapshot con la struttura corrente sia uno con la struttura della beta precedente. [Formato del backup](formato-backup.md)

## Limiti del collaudo

L’emulatore è adatto alla verifica dei flussi, della posizione controllata e della consultazione offline. La precisione delle rilevazioni, il comportamento con ostacoli e riflessioni, la qualità GNSS su ricevitori diversi e le coordinate fornite dalle applicazioni fotocamera richiedono prove sul campo. Anche i tempi di acquisizione e il flusso di aggiornamento dal gestore installazioni Android richiedono una verifica sui dispositivi supportati.
