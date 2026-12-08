# Verifiche di Catasto Italia v0.3.0-beta.1

La beta usa l’identificativo `it.catastoitalia.app`, il tag `v0.3.0-beta.1` e `versionCode 5`. La prova di aggiornamento parte dal codice di `v0.2.2-alpha01` e verifica i dati dopo l’installazione sostitutiva e il riavvio senza rete. Firma di distribuzione e verifica dell’aggiornamento usano procedure distinte. [Firma e pubblicazione](firma-release.md)

## Rapporti e archivio

La CI genera documenti da mappali salvati, con e senza lettura dell’operatore. I test DOCX controllano testo modificabile, tabelle, allegati e struttura del pacchetto. La prova di aggiornamento verifica i PDF, le foto, il logo e le preferenze esistenti, oltre al rinnovo delle condizioni.

I backup possono contenere informazioni personali. Conservare file e password separatamente quando il backup è protetto. L’anteprima del ripristino serve a controllare i contenuti e la gestione dei duplicati prima della conferma. La condivisione di una fotografia originale può includerne i metadati.

La schermata di riepilogo è stata catturata su emulatore dopo la creazione di un archivio ZIP per Bizzarone. [Screenshot del riepilogo ZIP](screenshots/beta-archivio-zip.png)

## GNSS e dispositivi fisici

Le prove automatiche verificano i flussi software, la validazione delle letture e la cartografia reale di Bizzarone e Milano. Le letture deterministiche introdotte in emulatore non misurano il ricevitore GNSS. Verificare su hardware reale visibilità e utilizzo delle costellazioni, frequenze riportate, prestazioni al chiuso e all’aperto, stabilità del fix e consumo energetico. La posizione della mappa online può determinare quali tasselli vengono richiesti. [Informativa privacy](../PRIVACY.md)

L’acquisizione usa il provider satellitare di Android. `GnssStatus` distingue i satelliti rilevati da quelli usati nel fix e, dove riportata, espone la frequenza della portante. L’eventuale supporto SBAS, compreso EGNOS, dipende dal ricevitore. Le API Android per le misure grezze permettono analisi dei segnali sui dispositivi compatibili. Una correzione RTK o differenziale richiede anche dati di correzione, una soluzione posizionale compatibile e prove su hardware. La beta non integra un servizio di correzione verificato. [Misure GNSS Android](https://developer.android.com/develop/sensors-and-location/sensors/gnss) · [GnssStatus](https://developer.android.com/reference/android/location/GnssStatus)

Screenshot, esempi di documenti ed esiti strumentali sono disponibili nell’artefatto `rapporti-emulatore` delle verifiche Android associate alla versione. [Esecuzioni Android su main](https://github.com/petto10/catasto-android/actions/workflows/android.yml?query=branch%3Amain)
