# Informativa privacy di Catasto Italia

## Ambito

Questa informativa riguarda l’app Android distribuita dal progetto Catasto Italia. È consultabile anche senza accettare le condizioni d’uso. L’accettazione delle condizioni documenta l’uso dell’app. L’accesso alla posizione è gestito separatamente dai permessi di Android. [Condizioni d’uso](TERMS_OF_USE.md)

## Dati trattati sul dispositivo

- L’archivio privato conserva mappali, geometrie, sopralluoghi, annotazioni, fotografie e riferimenti catastali salvati. Una fotografia può conservare il riferimento catastale bloccato, le eventuali rettifiche, le rilevazioni disponibili dell’operatore e la posizione eventualmente registrata dalla fotocamera nei metadati dello scatto. La fotografia originale può contenere più informazioni del PDF o della copia che scegli di condividere.
- Le letture di posizione vengono elaborate sul dispositivo per mostrare il punto, stimare la precisione e verificare la compatibilità con il contesto catastale. L’app richiede il permesso Android per le nuove letture. Puoi revocarlo nelle impostazioni di Android.
- Il sopralluogo attivo conserva localmente il tempo trascorso e il mappale confermato. Le letture vengono elaborate sul dispositivo per proporre un cambio di mappale durante il sopralluogo.
- Lo stato GNSS mostra sul dispositivo i dati satellitari che Android espone, quali satelliti visibili o usati, costellazioni e frequenze. L’acquisizione e l’affinamento della posizione possono funzionare offline. Le letture conservate in un rilievo seguono le regole dell’archivio e delle sue esportazioni.
- Il profilo operatore facoltativo può contenere nome, qualifica, ufficio, ente, recapito professionale e identificativi dichiarati. Un nuovo sopralluogo può conservarne una copia per le relazioni e le esportazioni successive. La modifica del profilo si applica ai nuovi sopralluoghi.
- Restano sul dispositivo le preferenze, il logo predefinito, i dati di intestazione, la data e la versione di accettazione delle condizioni e le dichiarazioni conservate per gli elementi personalizzati. Le dichiarazioni per i singoli documenti PDF e Word sono richieste durante la generazione.
- Le mappe scaricate, la cache cartografica e le copie temporanee delle esportazioni possono occupare spazio locale. L’app configura il backup Android come disabilitato.

L’app non richiede un account e non integra telemetria, pubblicità, monitoraggio o invio remoto delle accettazioni. Le connessioni necessarie per dati e mappe sono descritte di seguito.

## Fotocamera, esportazioni e destinazioni scelte

L’app fotocamera chiamata da Android riceve accesso temporaneo al file dello scatto. Quando esporti un documento o apri una posizione in un navigatore, l’app scelta può ricevere i file o le coordinate necessarie. Una destinazione di salvataggio fornita da un’altra app può sincronizzare i dati secondo le impostazioni del dispositivo. Controlla contenuto e destinatario prima di condividere, soprattutto per fotografie originali, coordinate e annotazioni.

I report possono essere generati in PDF e Word. Lo ZIP di un sopralluogo contiene i materiali scelti nel riepilogo di esportazione. Una fotografia originale può includere coordinate o altri metadati. Una copia con riferimenti impressi può riportare dati di rilievo. Verifica entrambe le versioni quando riduci le informazioni da condividere.

Il backup può includere dati e documenti dell’archivio, profilo, fotografie, logo e preferenze. La destinazione è scelta dall’utente tramite Android. L’opzione con password protegge il file esportato. Anche un backup protetto può esporre dati a chi ne conosce la password. Il ripristino non trasferisce l’accettazione delle condizioni d’uso.

## Connessioni esterne

Le connessioni dell’app ai servizi cartografici avvengono via HTTPS. I gestori ricevono l’indirizzo IP, i dati tecnici della richiesta e le informazioni indicate per ciascun servizio. Ogni fornitore gestisce i propri servizi secondo le condizioni e le informative applicabili.

### GitHub e CDN per il catalogo e i pacchetti

L’app accede alle release pubbliche di Catasto Data per il manifest e per i pacchetti richiesti. GitHub e le CDN coinvolte ricevono il percorso del manifest o dell’asset, le intestazioni HTTP e, nelle richieste parziali, l’intervallo di byte. Il nome di un pacchetto può indicare il Comune o l’area selezionata. Gli aggiornamenti automatici, se attivati, possono raggiungere questi servizi in background su reti senza limiti di dati. [Catasto Data](https://github.com/petto10/catasto-data) · [Informativa GitHub](https://docs.github.com/it/site-policy/privacy-policies/github-general-privacy-statement)

La funzione Aggiornamenti controlla le release pubbliche di `petto10/catasto-android`, incluse le pre-release. Con un download richiesto dall’utente, GitHub e le CDN coinvolte ricevono le normali informazioni della richiesta HTTP e il percorso degli asset scaricati. La verifica del pacchetto Android e il confronto con la versione installata avvengono sul dispositivo. [Release dell’app](https://github.com/petto10/catasto-android/releases)

### OpenFreeMap per la base stradale

La base stradale online richiede i metadati della mappa e i tasselli `z/x/y` dell’area visualizzata. Se scarichi un riquadro per la consultazione locale, il servizio riceve le richieste per i tasselli di quell’area. [Condizioni OpenFreeMap](https://openfreemap.org/tos/)

### Geoportale AGEA per le ortofoto

La vista delle ortofoto richiede i tasselli `z/y/x` dell’area visualizzata. Il download intenzionale per la consultazione offline è disponibile per la base stradale. [Informativa del Geoportale AGEA](https://geoportale.agea.gov.it/privacy-cookie)

Le coordinate GPS esatte sono elaborate localmente. Quando una mappa online è centrata sulla posizione, le coordinate dei tasselli richiesti possono rivelare al fornitore l’area approssimativa in cui ti trovi. Puoi disattivare le basi online o usare **Solo catasto** con le mappe già scaricate. I link esterni che apri volontariamente sono gestiti dal browser o dall’app scelta.

## Registro diagnostico

Il registro diagnostico locale è limitato a 32 KiB. Registra orari, categorie di errore, riferimenti tecnici al codice e, quando Android lo consente, esiti di terminazione. Esclude coordinate precise, fotografie, nominativi, annotazioni personali, messaggi delle eccezioni e tracce di sistema integrali. L’esportazione manuale aggiunge versioni, modello del dispositivo e informazioni su memoria e motore cartografico. Puoi cancellare il registro nelle impostazioni oppure esportarlo verso una destinazione che scegli.

## Conservazione, accesso e richieste

I dati dell’archivio rimangono nel dispositivo finché li rimuovi, ripristini i dati dell’app o la disinstalli. Le funzioni di archivio consentono l’accesso e l’esportazione dei contenuti esistenti anche quando non accetti le condizioni. Puoi rimuovere mappe, logo e altri contenuti dalle relative schermate. I file già esportati restano nella destinazione scelta e la loro cancellazione avviene da lì.

Per domande sul funzionamento pubblicato usa il canale del progetto. Le segnalazioni di GitHub sono pubbliche. Per tutelare le persone interessate, evita di inserire nei ticket coordinate, fotografie, nominativi, annotazioni o documenti riservati. Per le richieste che riguardano il trattamento di un fornitore esterno, usa i recapiti della sua informativa. [Canale del progetto](https://github.com/petto10/catasto-android/issues)
