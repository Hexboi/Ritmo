![Ritmo · Riprenditi il tuo tempo](docs/images/banner.png)

<p align="center">
  <a href="https://github.com/Hexboi/Ritmo/releases/latest/download/Ritmo.apk"><img src="docs/images/scarica-apk.svg" width="336" alt="Scarica l’APK di Ritmo per Android, ultima versione stabile"></a>
  <br>
  <strong>Android 6.0 e successivi</strong> · Uso personale gratuito · Nessun account richiesto
  <br>
  <a href="https://github.com/Hexboi/Ritmo/releases/latest">Note di rilascio</a> · <a href="https://github.com/Hexboi/Ritmo/releases/latest/download/SHA256SUMS.txt">Impronte SHA-256</a> · <a href="#licenza-e-attribuzione">Licenza</a>
</p>

**Ritmo ti aiuta a decidere quando e per quanto tempo usare le app.** Puoi dedicare un’ora al giorno a tutti i social insieme, interrompere una sessione dopo venti minuti o lasciare disponibili solo le app che ti servono per studiare. Regole e statistiche restano sul telefono. L’app funziona offline in italiano, inglese, spagnolo e francese.

<p align="center">
  <a href="docs/ritmo-demo.mp4"><img src="docs/ritmo-anteprima.gif" width="600" alt="Dalle statistiche settimanali al gruppo Svago, al timer Focus e alla schermata di pausa"></a>
</p>

<p align="center">
  <a href="docs/ritmo-demo.mp4?raw=true"><strong>Guarda la demo</strong></a> · MP4 · 21 secondi · Senza audio
</p>

## App e gruppi

In **Le mie app** scegli una singola app. In **I miei gruppi** puoi applicare gli stessi controlli a più app insieme. Compila solo i campi che ti interessano.

| Controllo | Come funziona |
| --- | --- |
| Minuti e aperture al giorno | Decidi quanto tempo dedicare alle app e quante volte aprirle. I contatori ripartono a mezzanotte. |
| Sessioni e pause | Scegli la durata di una sessione e quanto aspettare prima di iniziare la successiva. |
| Tolleranza al rientro | Se torni alla stessa app entro il tempo scelto, riprendi la sessione senza consumare un’altra apertura. |
| Fasce orarie | Indica quando consentire o bloccare l’uso nei diversi giorni della settimana, anche a cavallo della mezzanotte. |

Se assegni **60 minuti al gruppo Svago** e ne usi 40 per i video, te ne restano 20 per tutte le app del gruppo. Passare da un’app all’altra conta come una nuova apertura e continua la stessa sessione. La pausa vale per tutto il gruppo.

Quando un’app ha anche un limite individuale, devono consentire l’accesso sia la sua regola sia quelle dei gruppi a cui appartiene. Usa **Posso aprire l’app adesso?** per simulare l’effetto delle regole.

<p align="center">
  <img src="docs/images/gruppo.png" width="30%" alt="Modifica dei limiti condivisi, con 60 minuti al giorno e 30 secondi di tolleranza">
  <img src="docs/images/focus.png" width="30%" alt="Scelta della durata e delle app da sospendere durante Focus">
  <img src="docs/images/statistiche.png" width="30%" alt="Tempi giornalieri e media della settimana nel tema scuro">
</p>

<p align="center"><em>Schermate dell’app con dati di esempio</em></p>

## Focus

- **Timer** per concentrarti subito, da 1 minuto a 24 ore.
- **Programma settimanale** per ripetere una o più fasce nei giorni che scegli.

Per ciascuna modalità puoi sospendere tutte le app non essenziali, bloccare solo un gruppo oppure consentire un gruppo e sospendere le altre. Puoi creare un gruppo solo per Focus, senza assegnargli limiti quotidiani.

Per esempio, durante lo studio puoi lasciare disponibili dizionario e app per gli appunti. Se hai anche un timer attivo o un limite individuale, l’eccezione del programma settimanale lascia in vigore quelle regole.

Con **Non disturbare durante Focus**, Ritmo chiede ad Android di silenziare suonerie e notifiche. Sveglie, contenuti multimediali ed eccezioni di sistema possono restare udibili. A schermo spento Android può ritardare il cambio di modalità.

### Cosa succede al limite

Ritmo rileva il cambio di app e mostra un avviso sopra l’app in pausa. Puoi tornare alla Home o scegliere **Emergenza** per continuare fino a quando esci. Il tempo continua a contare se hai limiti attivi. Restano disponibili le funzioni essenziali, tra cui telefono, Home, tastiera, impostazioni e Ritmo.

## Installazione

1. [Scarica l’ultima versione stabile di Ritmo](https://github.com/Hexboi/Ritmo/releases/latest/download/Ritmo.apk) e confronta l’impronta dell’APK con quella in [SHA256SUMS.txt](https://github.com/Hexboi/Ritmo/releases/latest/download/SHA256SUMS.txt).
2. Apri l’APK sul telefono e segui le indicazioni di Android.
3. Apri Ritmo, tocca lo scudo **Controlli** e scegli **Accessibilità**. Leggi l’informativa e, se accetti, abilita **Ritmo · Limiti di utilizzo** nelle impostazioni di Android.
4. Riapri **Controlli** e verifica che accanto ad **Accessibilità** compaia **Attivo**. Finché non imposti una regola o avvii Focus, è normale leggere **Nessun limite attivo** nella Home.
5. In **I miei gruppi** crea un gruppo con un’app di prova. In **Focus** scegli il timer da un minuto, seleziona il gruppo e tocca **Avvia Focus**. Apri l’app scelta per vedere l’avviso.

<details>
<summary>Come verificare il download</summary>

Nella cartella del file scaricato esegui il comando per il tuo sistema e confronta tutte le 64 cifre esadecimali con la riga dell’APK in `SHA256SUMS.txt`. Se il nome nella riga include il numero di versione, l’impronta deve comunque coincidere con quella di `Ritmo.apk`.

| Sistema | Comando |
| --- | --- |
| Windows PowerShell | `Get-FileHash .\Ritmo.apk -Algorithm SHA256` |
| macOS | `shasum -a 256 Ritmo.apk` |
| Linux | `sha256sum Ritmo.apk` |

Se i valori differiscono, interrompi l’installazione.

Se hai gli strumenti di sviluppo Android, puoi controllare anche la firma con `apksigner verify --print-certs Ritmo.apk`. L’impronta SHA-256 del certificato pubblico di Ritmo è `fd49edbd92c6112fe000b6184cfc6738fb2a5e5d52db57a5de13c09b03ff686f`.

Se Android segnala una firma incompatibile, verifica l’origine della copia già installata. Disinstallare Ritmo cancella i dati locali.

</details>

<details>
<summary>Se i controlli tardano dopo un riavvio</summary>

Dopo lo sblocco Android deve ricollegare il servizio di Accessibilità. Apri Ritmo e verifica lo stato dei controlli. Alcuni produttori limitano le app in background. Segui i suggerimenti per la batteria mostrati da Ritmo sul tuo dispositivo.

Su Xiaomi o Redmi, se i blocchi tardano o non compaiono, puoi scegliere **Nessuna restrizione** per la sola Ritmo e riaprirla dalla sua icona. Questa scelta può aumentare il consumo della batteria.

</details>

## Statistiche e privacy

In **Statistiche** confronta tempo di utilizzo e aperture per giorno, settimana, mese, anno o intervallo personalizzato. Ritmo funziona senza account, pubblicità e connessione a Internet.

| Accesso | Quando serve | Cosa permette |
| --- | --- | --- |
| Accessibilità | Per applicare i limiti e Focus | Riconosce i cambi di app dagli identificativi, senza leggere testi o messaggi. Registra tempi e aperture per le app con limiti attivi. Il solo Focus non crea uno storico. |
| Dati di utilizzo | Facoltativo, per importare lo storico | Android rende disponibili le statistiche di tutte le app. Ritmo importa solo i tempi dei giorni precedenti per le app con regole o nei gruppi, anche con limiti sospesi o gruppi usati solo per Focus. L’importazione comprende anche le app aggiunte in seguito finché resta attiva. |
| Non disturbare | Facoltativo, per il silenzioso | Consente di chiedere ad Android di silenziare suonerie e notifiche durante Focus. |

Puoi revocare gli accessi nelle impostazioni di Android. Regole e storico restano nella memoria privata dell’app, esclusa dai backup Android. Per eliminare lo storico di un’app rimuovi la sua regola individuale e toglila da tutti i gruppi. Per cancellare tutto, elimina i dati di Ritmo dalle impostazioni di Android.

L’[informativa completa](docs/privacy.html) è disponibile in quattro lingue. Puoi aprire il file HTML in un browser anche offline.

## Licenza e attribuzione

Puoi scaricare e usare Ritmo gratuitamente per uso personale. Il codice originale di Ritmo e la relativa app sono distribuiti con la [PolyForm Noncommercial License 1.0.0](LICENSE). Puoi studiare e modificare il software per scopi non commerciali. La licenza definisce gli usi consentiti, inclusi quelli di determinate organizzazioni.

**Se condividi un fork, un APK o anche solo una parte del codice**, fornisci a chi lo riceve il [testo della licenza](LICENSE) oppure il suo [URL ufficiale](https://polyformproject.org/licenses/noncommercial/1.0.0). Trasmetti anche le righe che iniziano con `Required Notice:` nel file [NOTICE](NOTICE), riportate qui per comodità.

```text
Required Notice: Ritmo (it.timeapp)
```

Il modo più semplice per rispettare queste condizioni in un fork è conservare `LICENSE` e `NOTICE`. Se modifichi Ritmo solo per te, puoi tenere le modifiche private.

In **Impostazioni** → [**Informazioni e licenze**](docs/images/licenze.png) trovi la versione installata, una sintesi nella lingua dell’app e i documenti originali consultabili offline. In caso di dubbi fa fede il testo della licenza.

### Componenti di terze parti

Le dipendenze conservano le proprie licenze. Gli [avvisi di terze parti](THIRD-PARTY-NOTICES.md) identificano i componenti inclusi e rimandano alla [Apache License 2.0](LICENSE-APACHE-2.0.txt) e alla [GPL v2 con Classpath Exception](LICENSE-DESUGAR.txt).

Per supportare le versioni meno recenti di Android, Ritmo include parti di `desugar_jdk_libs`. La release accompagna l’APK con `desugar_jdk_libs-2.1.5-sources.zip`, un archivio separato dei [sorgenti della libreria](https://github.com/google/desugar_jdk_libs/tree/73170c345e6a762fc6a1f0301bb15218850023ef). Per installare Ritmo basta l’APK.

## Compilazione e test

Servono **JDK 21**, Android SDK **Platform 36** e **Build Tools 35.0.0**. Apri la cartella principale in Android Studio oppure configura `ANDROID_HOME` e usa il Gradle Wrapper incluso. La prima compilazione e i primi test richiedono una connessione per scaricare le dipendenze.

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :app:lintDebug :app:lintRelease
./gradlew :app:assembleRelease
```

Su Windows usa `.\gradlew.bat` al posto di `./gradlew`. I test usano JUnit e Robolectric.

Gradle copia i cinque documenti di licenza e attribuzione dalla radice del progetto nell’APK. Se aggiorni gli avvisi, modifica i file originali e ricompila l’app.

- Il pacchetto di sviluppo si trova in `app/build/outputs/apk/debug/app-debug.apk`.
- La compilazione di rilascio produce `app/build/outputs/apk/release/app-release-unsigned.apk`. Per distribuirlo occorre firmarlo con una chiave privata custodita fuori dal repository.

Entrambe le varianti usano l’identificativo `it.timeapp`. Per provare una build con firma diversa senza perdere i dati dell’installazione principale, usa un emulatore o un dispositivo di prova.

### Pubblicare un aggiornamento

Allega alla bozza della release l’APK firmato con il nome esatto `Ritmo.apk` e il file `SHA256SUMS.txt` aggiornato. Quando la contrassegni come ultima release stabile (*Latest*), il pulsante di download punta al nuovo APK senza modifiche al README.
