# Changelog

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
