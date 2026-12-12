# Changelog

## v0.5.0-beta.1

Application ID `it.catastoitalia.app`, version code 6.

- Sopralluogo attivo con contatore, pausa e ripresa. L’app può proporre la conferma di un nuovo mappale quando registra letture GNSS compatibili e sufficientemente stabili.
- Il rilievo fotografico distingue il riferimento catastale bloccato, la posizione registrata dall’app e le coordinate eventualmente fornite dalla fotocamera. Le fotografie storiche conservano i dati con cui erano state archiviate.
- Le foto dei sopralluoghi possono avere una descrizione e un ordine. Le rettifiche del riferimento catastale sono registrate separatamente dall’associazione originaria.
- Archivio con gallerie per mappale, punti fotografici selezionabili sulla mappa e ZIP organizzati per comune, foglio e particella.
- Relazioni PDF e Word con inquadramento complessivo, estratti per mappale, fotografie numerate e scelta tra una o due foto per riga o foto a pagina intera.
- La verifica di aggiornamento parte dal codice esatto della beta 0.3 pubblicata e controlla la conservazione offline dell’archivio, delle mappe e delle preferenze. Il controllo aggiornamenti della 0.3 riconosce i metadati della nuova pre-release.

## v0.3.0-beta.1

Prima beta di Catasto Italia. Application ID `it.catastoitalia.app`, version code 5.

- Aggiornamenti dell’app da GitHub Releases, comprese alpha e beta. Controllo manuale e automatico, avanzamento del download e verifica del pacchetto prima della conferma Android.
- Acquisizioni GNSS di 20, 60 e 120 secondi e schermata con le informazioni satellitari fornite dal dispositivo. Le stime restano indicative anche nelle modalità più lunghe.
- Profilo operatore facoltativo con qualifiche autodichiarate, categorie di sopralluogo e filtri d’archivio. I sopralluoghi salvano il profilo associato al momento della creazione.
- Esportazione Word modificabile e archivio ZIP selettivo dei sopralluoghi. Dichiarazioni nell’interfaccia e attribuzioni nei documenti.
- Backup e ripristino locale con anteprima, controlli di integrità, gestione dei duplicati e protezione facoltativa con password.
- Condizioni d’uso 2.0 e informativa privacy aggiornate per la beta.

## v0.2.2-alpha01

Application ID `it.catastoitalia.app`, version code 4.

- Conferma del rilievo prima di salvare un mappale o di aprire la fotocamera. Mostra posizione dell’operatore, precisione, età e qualità del fix, con nuova acquisizione di 20 secondi e salvataggio manuale confermato.
- Associazione del fix valido anche a una selezione catastale manuale. I nuovi rilievi distinguono il punto dell’operatore, la geometria catastale e le coordinate effettive dello scatto disponibili nei metadati.
- PDF con coordinate GPS anche in assenza della sola precisione. Il report include data, distanza dal confine e affidabilità quando registrate.
- Impostazioni **Report PDF** per logo, intestazione, organizzazione, ufficio, rilevatore, titolo e sezioni. Le modifiche a un singolo PDF sono indipendenti dai valori predefiniti.
- Condizioni d’uso e informativa privacy consultabili offline. Accettazione delle condizioni registrata sul dispositivo, con accesso all’esportazione dei dati esistenti anche durante la mancata accettazione.
- Conferma dei diritti per loghi e intestazioni e dichiarazione esplicita a ogni generazione PDF. Gli allegati PDF conservano i dati tecnici e le attribuzioni delle fonti.

## v0.2.1-alpha01

Application ID `it.catastoitalia.app`, version code 3.

- Stabilizzazione della mappa durante zoom, spostamenti, cambio di base e navigazione tra schede.
- Diagnostica locale dalle impostazioni con registro limitato, riepilogo del dispositivo, esportazione manuale e cancellazione.
- Ortofoto AGEA 2024 nella base aerea online per le aree coperte, con attribuzione della fonte.
- Filtri per la qualità e l’età delle posizioni GPS e affinamento prudenziale durante la rilevazione di 20 secondi.
- Nuova icona dal PNG approvato. Varianti adattiva, monocromatica, tradizionale e schermata di avvio.
- Prova di aggiornamento dalla 0.2.0 con controllo offline delle mappe, dell’archivio, delle foto, dei PDF e delle impostazioni.

## v0.2.0-alpha01

Prima versione candidata alla distribuzione di Catasto Italia. Application ID `it.catastoitalia.app`, version code 2.

- Affinamento offline della posizione vicina al confine. Stima a tre stati, raggio prudenziale, elenco dei mappali compatibili, verifica della copertura adiacente e rilevazione di 20 secondi. La selezione manuale rimane identificabile nell’archivio.
- Archivio locale ricercabile di mappali e sopralluoghi. Ogni registrazione conserva il riferimento, la geometria, la versione cartografica e le informazioni GPS disponibili al momento del rilievo.
- Rilievo fotografico con riferimento bloccato prima della fotocamera. Originale e JPEG con dati catastali restano separati. La posizione del rilievo e quella dello scatto, quando disponibile, hanno campi distinti.
- PDF A4 offline per singolo mappale o sopralluogo multiplo. Il PDF supporta logo, intestazione, estratto geometrico, coordinate, fotografie, QR, annotazioni e spazio per la firma.
- Pipeline per test di aggiornamento a firma compatibile e firma persistente di distribuzione. Gli asset di una pre-release devono includere i checksum SHA-256.
- Compatibilità con il manifest pubblico Catasto Data schema 1 e sperimentazione di etichette più leggibili. La base satellitare EOX 2016 rimane disponibile senza costi obbligatori.

La build 0.1.0-alpha01 è stata usata per il collaudo interno e come base per verificare la migrazione.
