# Privacy e limiti della versione Alpha

L’app non richiede un account e non integra pubblicità, telemetria o servizi di monitoraggio. Avvia il GPS dopo il consenso Android, usa le letture sul dispositivo e sospende l’acquisizione quando la schermata esce dal primo piano. Preferiti e file installati risiedono nell’area privata. Il backup Android dell’app è disabilitato. La condivisione delle coordinate e l’apertura di un’altra app di navigazione partono solo da un’azione dell’utente. L’app di destinazione riceve le coordinate che l’utente sceglie di condividere o usare.

## Sopralluoghi e scatti

Titoli, note, coordinate, precisione, versione cartografica, logo e fotografie restano nell’area privata del dispositivo. L’app conserva il riferimento scelto al momento della conferma. La seconda posizione, se presente, proviene dai metadati GPS dell’originale della fotocamera. Per gli scatti senza posizione GPS originale, la didascalia può mostrare il punto rappresentativo del mappale, esplicitamente identificato come tale.

La fotocamera scelta dal sistema riceve un permesso temporaneo di scrittura sul solo file dello scatto. Il file originale rimane intatto, compresi eventuali metadati. La condivisione di una foto o di un PDF consegna i dati inclusi all’app scelta dall’utente. Quando le coordinate o il GPS sono esclusi dal PDF, le immagini vengono inserite senza la didascalia sovraimpressa. I QR dei report vengono generati localmente.

## Diagnostica

Il registro privato occupa fino a 32 KiB. Conserva orario, tipo di errore e riferimenti al codice dei componenti riconosciuti. Da Android 11 può includere l’esito di terminazione fornito dal sistema. Il registro esclude messaggi delle eccezioni, fotografie, coordinate precise e tracce di sistema integrali. L’esportazione manuale aggiunge versione dell’app, versione Android, modello del dispositivo e informazioni su memoria e motore cartografico. Le impostazioni consentono di cancellare gli eventi dal dispositivo.

## Connessioni

| Destinazione | Informazioni ricevute |
| --- | --- |
| GitHub Releases e CDN di GitHub | Indirizzo IP, intestazioni HTTP, eventuale intervallo di byte e nome dell’asset richiesto. Il nome identifica il pacchetto scelto. |
| OpenFreeMap | Indirizzo IP, intestazioni HTTP e coordinate di tassello `z/x/y` della vista o dell’area selezionata per il salvataggio. |
| Geoportale AGEA | Indirizzo IP, intestazioni HTTP e coordinate di tassello `z/y/x` delle ortofoto visibili. |

La posizione GPS esatta viene usata localmente per disegnare la posizione e per le query catastali. Se segui il GPS con una base online, la richiesta dei tasselli può rivelare approssimativamente l’area visualizzata al fornitore. Disabilita le basi online nel selettore oppure scegli **Solo catasto** per la consultazione senza tali richieste. Le richieste ai servizi di mappa passano per HTTPS. Le applicazioni a cui condividi file o coordinate applicano le loro condizioni.

## Qualità dei dati e della posizione

- La disponibilità iniziale segue il manifest pubblico, che copre la Lombardia. Un indice GPS regionale è separato dai pacchetti comunali. Le informazioni amministrative e catastali possono avere codici diversi.
- L’app confronta la precisione dichiarata da Android con la distanza dai contorni, aggiunge un margine operativo di 2 m per la cartografia e tiene conto di 25 m aggiuntivi per gli indici amministrativi generalizzati. Sono soglie prudenziali applicative e non rappresentano una precisione certificata. Sopra 150 m di incertezza l’app mostra che il GPS non può identificare un mappale.
- La nuova rilevazione dura 20 secondi. Scarta i campioni anomali e mantiene un’incertezza almeno pari a quella tipica delle letture trattenute. Campioni ravvicinati possono condividere uno stesso errore. Un esito verde indica compatibilità alle soglie del modello, senza valore di accertamento.
- Particelle duplicate o sovrapposte possono essere compatibili allo stesso tempo. Le geometrie topologicamente invalide sono conservate nel GeoPackage e, per l’analisi, riparate soltanto in memoria. Una riparazione non produce uno stato verde.
- L’indice GPS contiene Magasa e Valvestino. La pubblicazione iniziale non distribuisce i loro pacchetti catastali, di competenza di Trento.
- Le misure usano la geometria sul terreno su ellissoide WGS 84. La proiezione e la semplificazione delle tile servono alla visualizzazione. La superficie censuaria non è presente nella pubblicazione.
- Gli ID interni delle particelle sono validi entro una versione del pacchetto. Dopo un aggiornamento l’app può riaprire un preferito per riferimento originale se il risultato è univoco. I duplicati richiedono una nuova selezione.

## Basi e strumenti

- La base stradale scaricabile copre circa 10 × 10 km intorno al centro della mappa e arriva allo zoom 14. Scaricare un’altra area sostituisce la copia offline precedente, dopo che il nuovo archivio è stato scritto. I limiti del servizio sono 3.000 tasselli e 50 MB. Le parcelle continuano a essere consultabili anche oltre il riquadro stradale scaricato, se è installato il comune corrispondente.
- La base **Ortofoto AGEA** usa il volo 2024 online. Comprende la Lombardia e altre aree del volo. Le immagini arrivano allo zoom nativo 18 e raffigurano il territorio all’epoca della ripresa. [Copertura, licenza e servizio](base-satellitare.md)
- La navigazione apre la destinazione in un’app compatibile sul dispositivo. Disponibilità di itinerari, instradamento e connettività dipendono da quell’app. GPX esporta il punto della particella e i contorni come tracce separate. KML e GeoJSON esportano la struttura dei poligoni inclusi i fori.
- La pubblicazione su Google Play, la calibrazione su dispositivi fisici e il collaudo con GNSS reale restano attività di verifica successive.
