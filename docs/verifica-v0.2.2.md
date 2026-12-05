# Verifiche per Catasto Italia v0.2.2-alpha01

La baseline è il tag pubblicato `v0.2.1-alpha01`. L’app mantiene `it.catastoitalia.app` e usa `versionCode 4`. [CI Android](https://github.com/petto10/catasto-android/actions/workflows/android.yml) · [Firma](firma-release.md)

## Acquisizione e archivio

La 0.2.1 salvava direttamente il mappale, anche se il GPS era disattivato o l’ultima lettura era scaduta. Aggiungendo una selezione a un sopralluogo poteva riusare una scheda con lo stesso riferimento e una lettura precedente. La nuova conferma distingue il riferimento catastale dal punto dell’operatore. Mostra età, precisione e qualità della lettura e permette di confermare il salvataggio manuale o acquisire per altri 20 secondi.

Le coordinate dell’operatore vengono bloccate insieme al riferimento prima della fotocamera e salvate separatamente dalle eventuali coordinate GPS dello scatto. La riapertura di una scheda storica usa le informazioni già archiviate. Il codice salva i nuovi rilievi nei campi già disponibili in SQLite.

La prova strumentale usa il pacchetto pubblicato di Bizzarone. Apre una particella reale, salva una scheda con conferma senza GPS e una seconda scheda con una lettura deterministica introdotta nella pipeline Android. Confronta origine, coordinate, precisione e data rilette dall’archivio. I PDF generati dai due record rimangono nel rapporto della CI.

## Report PDF

La 0.2.1 ometteva la sezione GPS quando la precisione della lettura era assente, anche se erano presenti le coordinate. La 0.2.2 mostra i campi registrati e indica l’assenza della precisione quando necessario. Il PDF distingue posizione dell’operatore e punto rappresentativo del mappale.

**Impostazioni → Report PDF** conserva i valori predefiniti e il logo locale usato dalle versioni precedenti. La configurazione di un PDF parte dalle preferenze salvate. Le personalizzazioni della singola esportazione valgono per quel PDF.

## Condizioni, privacy ed esportazione

L’app include le condizioni d’uso, l’informativa privacy e le avvertenze in italiano. Le condizioni sono consultabili offline. Data e versione dell’accettazione vengono salvate in locale. Durante la mancata accettazione l’archivio rimane disponibile per la consultazione e l’esportazione dei contenuti esistenti.

L’app richiede la dichiarazione per gli elementi personalizzati dei PDF e la conferma di responsabilità a ogni generazione. Le dichiarazioni compaiono nell’interfaccia. Il PDF conserva le attribuzioni delle fonti e le informazioni tecniche del rilievo. [Condizioni d’uso](../TERMS_OF_USE.md) · [Informativa privacy](../PRIVACY.md) · [Punti legali da verificare](verifica-legale.md)

## Aggiornamento e collaudo sul campo

La pipeline esercita l’aggiornamento dalla 0.2.1 a firma compatibile e riapre senza rete dati catastali, sopralluoghi, foto, PDF e logo. La disponibilità delle funzioni GNSS e la qualità della stima all’aperto richiedono ancora un collaudo con un ricevitore fisico. La lettura immessa in emulatore verifica il flusso software e la conservazione dei dati.
