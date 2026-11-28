# FarmaFacile (MedTrack) — Gestione Domestica Farmaci & Dispositivi Medici

Applicazione Android nativa scritta in **Kotlin** (100% locale e privacy-first, pronta per **F-Droid**), progettata per la gestione domestica di farmaci e dispositivi medici tramite scansione di codici **GS1 DataMatrix**, consultazione sicura dei **fogli illustrativi (bugiardini)**, promemoria affidabili di **scadenze** e **dosi giornaliere** e replica locale offline dei cataloghi pubblici **AIFA** e **Dispositivi Medici del Ministero della Salute (RDM)**.

Package ID: `eu.frigo.farmafacile` · Licenza: **GPL-3.0**

---

## Funzionalità Principali

1. **Scansione GS1 DataMatrix (Farmaci & Dispositivi Medici)**:
   - Due flavor di distribuzione:
     - **`foss` (F-Droid Ready)**: motore scanner 100% open source basato su **ZXing** (`:integration:zxing`, Apache 2.0, zero dipendenze Google proprietarie).
     - **`gplay`**: motore scanner basato su **ML Kit Barcode Scanning** (`:integration:mlkit`).
   - Parser GS1 conforme agli standard GS1 Healthcare / UDI con tabella formale degli AI a lunghezza fissa e variabile (`01` GTIN, `17` Scadenza, `10` Lotto, `21` Seriale, `716` AIC, `240`/`241` REF/Codice Fabbricante).
   - **Ricerca a cascata**:
     1. Catalogo Farmaci AIFA (per codice AIC 9 cifre o fallback GTIN italiano).
     2. Catalogo Dispositivi Medici RDM (match esatto su REF/Codice Fabbricante, GTIN o numero RDM).
     3. Fallback inserimento manuale assistito con pre-compilazione di lotto, seriale e data di scadenza.

2. **Gestione Liste Prodotti (100% Locale)**:
   - Liste multiple personalizzate (es. *Casa*, *Viaggio*, *Armadietto Studio*) con conferma esplicita prima dell'eliminazione.
   - Protezione eliminazione farmaci con snackbar **"Annulla"** e stato **"TERMINATO"** a quantità `0` (senza perdere il prodotto né la sua posologia).
   - Badge visivi per l'urgenza di scadenza (scaduto / <30gg, 30–90gg, >90gg) e apertura sicura (`https`) del **Bugiardino** (con conferma prima di eventuali ricerche esterne).

3. **Promemoria & Gestione Dosi**:
   - **Riconciliazione centrale (`ReminderCoordinator`)**: allinea automaticamente tutti gli allarmi con il database all'avvio, dopo ogni modifica/eliminazione, al riavvio (`BOOT_COMPLETED`) e tramite worker giornaliero (`ReminderReconcileWorker`).
   - Notifiche di scadenza con anticipo configurabile (7, 15 o 30 giorni) e notifiche ricorrenti giornaliere per le dosi con azioni rapide **Assunto** / **Salta**.
   - Privacy sulla schermata di blocco (`VISIBILITY_PRIVATE` con versione pubblica generica) e guida esplicita ai permessi notifiche / sveglie esatte in Impostazioni.

4. **Download Resiliente & Importazione Atomica dei Cataloghi**:
   - Download su file `.part` cancellabile con `Range` + `If-Range`, validazione anti-HTML/magic-bytes ZIP e fail-fast su errori HTTP 4xx.
   - Importazione in streaming in **tabelle di staging** con validazione di sicurezza (soglia minima 80% rispetto al catalogo precedente) e swap atomico in `@Transaction` Room.

5. **Privacy**:
   - Tutti i dati personali restano esclusivamente sul dispositivo (`android:allowBackup="false"`, nessuna sincronizzazione cloud attiva, nessun tracker).

---

## Architettura Multi-Modulo

```
FarmaFacile
├── :core:model           # Dominio puro JVM (parser GS1, modelli, interfacce repository/scheduler, formatter)
├── :core:scanner         # Astrazione CameraX BarcodeFrameAnalyzer
├── :integration:zxing    # Implementazione FOSS (Apache 2.0) usata dal flavor `foss`
├── :integration:mlkit    # Implementazione ML Kit usata dal flavor `gplay`
└── :app                  # Compose Material 3, MVVM, Hilt, Room (2 DB separati), WorkManager, Notifiche
```

### 2 Database Room Separati
1. **`AifaCatalogDatabase` (`aifa_catalog.db`, v3)**: cataloghi pubblici AIFA (~150k righe) e Dispositivi Medici (~1,7M righe) con tabelle di staging atomiche e migrazioni esplicite.
2. **`MedTrackUserDatabase` (`medtrack_user.db`, v2)**: dati personali dell'utente (`medicine_lists`, `user_medicines`, `dose_logs` con indice univoco ISO), leggero e completamente separato dai cataloghi pubblici.

---

## Requisiti e Comandi di Build

- **JDK**: Java 17 (o compatibile per Gradle 8.13).
- **Android SDK**: `compileSdk 35`, `minSdk 26`, `targetSdk 35`.
- **Comandi principali**:
  ```bash
  # Test unitari su tutti i moduli e flavor
  ./gradlew :core:model:test :integration:zxing:testDebugUnitTest :app:testFossDebugUnitTest :app:testGplayDebugUnitTest

  # Lint sul flavor FOSS
  ./gradlew :app:lintFossDebug

  # Build Release con R8 (FOSS per F-Droid / GPlay)
  ./gradlew :app:assembleFossRelease :app:assembleGplayRelease
  ```
