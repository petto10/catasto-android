# Backup locale di Catasto Italia

La versione beta esporta un archivio ZIP oppure un file `.catbackup` protetto da password tramite il selettore documenti di Android. Il backup può contenere dati personali, fotografie e coordinate. L’app non trasmette automaticamente questi dati. Il fornitore della destinazione scelta può sincronizzare il file secondo le proprie impostazioni.

## ZIP, versione 1

Il primo elemento del file è `manifest.json`, codificato in UTF-8. Contiene `format` (`it.catastoitalia.backup`), `version` (`1`), `app_version`, `created_at` (millisecondi Unix) e `files`. Ogni elemento di `files` ha `path`, `size` (byte non compressi) e `sha256` (64 caratteri esadecimali minuscoli). I nomi sono percorsi relativi case-sensitive. Il ripristino rifiuta file non elencati, percorsi inattesi, duplicati e contenuti con dimensioni o SHA-256 discordanti. Il limite complessivo è di 32 GiB non compressi e 100.000 file.

- `survey/records.json` contiene le tabelle logiche `entries`, `inspections`, `inspection_entries` e `photos`. Catasto Italia 0.5 scrive lo schema logico `version` 2 e legge anche `version` 1. Usa identificativi stabili e riferimenti relativi. Conserva geometrie, note per mappale, interventi suggeriti, descrizioni, ordine e correzioni delle foto. I fix originari, pre-scatto ed EXIF sono distinti. Nei record precedenti, il fix pre-scatto rimane assente.
- `survey/photos/<uuid>/original.jpg` e `survey/photos/<uuid>/stamped.jpg` contengono le due copie delle fotografie.
- `settings.json` contiene le preferenze supportate per mappa, preferiti, vibrazione, aggiornamenti, report, categorie personalizzate e profilo. `report-logo` contiene l’immagine del logo, se presente.
- `documents/<sha256>/<nome>` contiene i documenti presenti nella memoria locale gestita da Catasto Italia e le esportazioni ancora nella sua cache. I tipi ammessi sono PDF, DOCX, ZIP, GeoJSON, KML e GPX. I documenti esportati in cartelle o app esterne vanno conservati separatamente. Dalle impostazioni si possono copiare i documenti ripristinati in una destinazione a scelta.
- Con l’opzione **Includi mappe scaricate**, `maps/packages/<regione>/<area>/<comune>/` contiene il pacchetto catastale attivo, `maps/gps/<regione>/` contiene il catalogo GPS locale e `maps/strade.pmtiles` contiene l’eventuale base stradale offline. I download in corso, le generazioni precedenti e le cache delle mappe online sono esclusi.

I file vengono estratti in un’area privata temporanea per controllare i checksum e mostrare l’anteprima. Per il ripristino serve spazio libero per la copia temporanea e per i dati aggiunti. Il ripristino unisce i dati. Un identificativo già presente conserva il contenuto locale. Le fotografie sono aggiunte solo se i riferimenti corrispondono. Le preferenze esistenti hanno precedenza, mentre i preferiti e le categorie vengono uniti. Una mappa già installata viene conservata. Le condizioni accettate, le dichiarazioni personali e per l’uso di loghi, i log diagnostici e la cache dell’aggiornamento dell’app non fanno parte del backup. Dopo l’importazione di un profilo si può confermare la dichiarazione dalle impostazioni. Alcune preferenze si applicano dal successivo riavvio dell’app.

La prima versione del formato è supportata dalla 0.3.0-beta.1. La versione dell’app salvata nel manifesto identifica la sorgente. La compatibilità si basa sulla versione del formato e sugli schemi logici, così un archivio con una versione sconosciuta viene rifiutato prima del ripristino.

## Involucro protetto da password

L’intestazione è composta dalla stringa ASCII `CATZENC1`, da 16 byte casuali di salt e da un prefisso nonce casuale di 8 byte. La chiave AES a 256 bit è derivata con PBKDF2-HMAC-SHA256 e 310.000 iterazioni. Il payload è il medesimo ZIP, suddiviso in blocchi da al massimo 1 MiB. Ogni blocco contiene la lunghezza in chiaro come intero big-endian a 32 bit e il testo cifrato da AES-GCM seguito dal tag di 16 byte. Il nonce è il prefisso seguito dal numero del blocco a partire da zero, codificato come intero big-endian a 32 bit. I dati autenticati addizionali sono l’intestazione, il numero del blocco e la lunghezza in chiaro. Un blocco finale di lunghezza zero ha un proprio tag e chiude l’archivio.

La password non è conservata dall’app. Un archivio protetto con password errata, dati alterati o blocco finale mancante viene rifiutato. Nel formato ZIP semplice, i checksum rilevano la corruzione dei dati ma il manifesto non è firmato. Usa copie provenienti da fonti fidate.
