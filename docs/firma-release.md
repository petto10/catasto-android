# Firma dell’APK per il pre-release

L’app distribuita direttamente da GitHub usa l’identificativo `it.catastoitalia.app`. Android conserva i dati nell’aggiornamento quando il nuovo APK ha lo stesso identificativo e un certificato compatibile. Le versioni successive incrementano `versionCode` e riusano lo stesso keystore e lo stesso alias. Le build di sviluppo 0.1 usavano un certificato debug, distinto dal certificato persistente previsto per il primo pre-release ufficiale 0.2. [Firma delle app Android](https://developer.android.com/studio/publish/app-signing)

## Custodia e configurazione

Il titolare del repository conserva il keystore e le password nel proprio sistema di custodia, con una copia di recupero protetta. Se serve creare la prima chiave, la generazione avviene sulla macchina del titolare. Android Studio supporta la creazione guidata del keystore e dell’alias. [Gestire una chiave di firma](https://developer.android.com/studio/publish/app-signing#generate-key)

Nel repository GitHub creare l’ambiente `android-release` e limitare i deployment al ramo `main`. Configurare questi segreti nell’ambiente. [Ambienti GitHub Actions](https://docs.github.com/actions/deployment/targeting-different-environments/managing-environments-for-deployment), [Segreti in GitHub Actions](https://docs.github.com/actions/security-guides/using-secrets-in-github-actions)

| Segreto | Contenuto |
| --- | --- |
| `CATASTO_RELEASE_KEYSTORE_B64` | Byte del keystore codificati Base64 su una riga |
| `CATASTO_RELEASE_KEY_ALIAS` | Alias della chiave di firma |
| `CATASTO_RELEASE_STORE_PASSWORD` | Password del keystore |
| `CATASTO_RELEASE_KEY_PASSWORD` | Password della chiave |
| `CATASTO_RELEASE_CERT_SHA256` | SHA-256 del certificato pubblico DER, 64 caratteri esadecimali senza separatori |

Il proprietario può calcolare l’impronta sul proprio dispositivo con `keytool -exportcert -keystore /percorso/chiave.jks -alias ALIAS | openssl dgst -sha256`. L’output contiene l’impronta pubblica da registrare. La chiave privata resta nel keystore. [Keytool](https://docs.oracle.com/en/java/javase/17/docs/specs/man/keytool.html)

Con GitHub CLI autenticato come amministratore del repository, il file si può inviare al segreto tramite lo standard input, evitando di inserirlo negli argomenti o nella cronologia del terminale. Su Bash, `base64 </percorso/chiave.jks | tr -d '\n' | gh secret set CATASTO_RELEASE_KEYSTORE_B64 --env android-release --repo petto10/catasto-android`. I segreti testuali si configurano tramite il prompt di `gh secret set NOME --env android-release --repo petto10/catasto-android`. [Gh secret set](https://cli.github.com/manual/gh_secret_set)

## Procedura di preparazione

1. Attendere la conclusione positiva della verifica automatica su `main` relativa al commit da distribuire.
2. Avviare il workflow **Firma APK Android** sullo stesso `main` indicando la versione e l’identificativo di quella verifica. Il workflow controlla ramo, commit ed esito prima di accedere all’ambiente di firma.
3. Scaricare l’artefatto firmato e verificare `SHA256SUMS.txt`. Il workflow controlla allineamento, validità della firma e corrispondenza con l’impronta configurata. Il keystore temporaneo viene eliminato al termine del comando di firma. [Apksigner](https://developer.android.com/tools/apksigner)

Il workflow prepara l’artefatto per la pubblicazione. La pubblicazione del pre-release su GitHub è un passaggio successivo alla verifica degli artefatti.

## Prova di aggiornamento

Nella verifica automatica la baseline di sviluppo con `versionCode` 1 e il candidato sono compilati in variante release e firmati con lo stesso certificato temporaneo. Il test strumentato scarica in baseline il pacchetto pubblicato di Bizzarone e l’indice GPS della Lombardia con WorkManager. Dopo `adb install -r`, verifica senza rete la persistenza delle versioni, delle impronte dei tre file, delle preferenze, di un preferito nel formato della baseline e della ricerca di `A898_000400.1`. La chiave di prova e gli APK intermedi restano confinati al runner. L’artefatto dei test conserva i rapporti delle due fasi.
