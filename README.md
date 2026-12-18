<div align="center">

# 🎙️ ThoughtDrop 💎
### *Continuous Voice & Text AI Intelligence — Android App & Web Studio*
**Built with Native Jetpack Compose, Modern Web Studio, Living Optical Glass UI & Multi-Modal AI**

<p align="center">
  <a href="https://thoughtdrop.pages.dev"><img src="https://img.shields.io/badge/Live%20Web%20Studio-thoughtdrop.pages.dev-FF3366.svg?style=for-the-badge&logo=cloudflarepages&logoColor=white" alt="Live Web Studio" /></a>
  <a href="https://github.com/MManjul/ThoughtDrop/releases/tag/v1.1.0"><img src="https://img.shields.io/badge/Download%20APK-v1.1.0%20Release-10B981.svg?style=for-the-badge&logo=android&logoColor=white" alt="Download APK" /></a>
  <a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-2.0-7F52FF.svg?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin" /></a>
  <a href="https://developer.mozilla.org/en-US/docs/Web/JavaScript"><img src="https://img.shields.io/badge/JavaScript-ES6+-F7DF1E.svg?style=for-the-badge&logo=javascript&logoColor=black" alt="JavaScript" /></a>
  <a href="https://developer.android.com/jetpack/compose"><img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4.svg?style=for-the-badge&logo=android&logoColor=white" alt="Jetpack Compose" /></a>
  <a href="https://firebase.google.com"><img src="https://img.shields.io/badge/Firebase-Firestore%20Sync-FFCA28.svg?style=for-the-badge&logo=firebase&logoColor=black" alt="Firebase" /></a>
  <a href="https://ai.google.dev/"><img src="https://img.shields.io/badge/Google%20Gemini-Multi--Modal%20AI-F59E0B.svg?style=for-the-badge&logo=google&logoColor=white" alt="Google Gemini" /></a>
  <a href="https://groq.com/"><img src="https://img.shields.io/badge/Groq-LPU%20Failover-F05A28.svg?style=for-the-badge&logoColor=white" alt="Groq" /></a>
  <a href="https://opensource.org/licenses/MIT"><img src="https://img.shields.io/badge/License-MIT-blue.svg?style=for-the-badge" alt="License" /></a>
</p>

<p align="center">
  <b>Never lose a spontaneous thought again.</b><br>
  Capture voice ideas on your phone or rough notes on your desktop — automatically synthesized into structured, actionable intelligence with real-time two-way cloud sync and executive PDF exports.
</p>

---

</div>

## 💡 The Philosophy: Zero Cognitive Friction

> *"Have you ever had a breakthrough idea hit you out of nowhere — while walking, commuting, right before sleep, or in the middle of a meeting — only to fumble for an app, stare at a blinking cursor, and realize... **it's gone**?*  
>  
> *Human working memory holds a fleeting spark for only 10 to 15 seconds. Traditional note tools force you through friction: unlock $\rightarrow$ search app $\rightarrow$ create file $\rightarrow$ categorize $\rightarrow$ type.*  
>  
> *ThoughtDrop was built to destroy that friction entirely."*

**ThoughtDrop** treats speech and stream-of-consciousness capture as the highest-bandwidth interface between human mind and computer:
* **Instant Android Capture**: Tap the Quick Settings Tile from your notification shade or the Home Screen widget to speak immediately.
* **ThoughtDrop Web Studio ([thoughtdrop.pages.dev](https://thoughtdrop.pages.dev))**: A desktop glass optical studio for drafting, keyboard shortcuts (`Ctrl+Enter`), and executive reviews.
* **Instant Two-Way Cloud Sync**: Thoughts captured on your phone appear in sub-seconds on your computer screen, and vice versa.
* **AI Synthesis**: Whether voice or messy raw notes, Gemini and Groq distill titles, executive summaries, bullet points, tags, and actionable checkable tasks.
* **100% BYOK & Private**: No centralized server reads your notes. Connect your own Google Gemini and Groq API keys with automatic failover rotation.

---

## 🌐 The Two Platforms

```
┌──────────────────────────────────────────────┐       ┌──────────────────────────────────────────────┐
│           📱 NATIVE ANDROID APP              │       │          💻 THOUGHTDROP WEB STUDIO           │
│                                              │       │          (thoughtdrop.pages.dev)             │
│ • Pure Jetpack Compose & Material 3          │       │ • Vanilla Modern ES6+ JavaScript & CSS3      │
│ • 3D Woven Particle Mesh Orb (Pure Canvas)   │       │ • Living Optical Glass & Crimson Neon HUD    │
│ • Direct AAC Voice Streaming to Gemini       │ ◄───► │ • Instant Markdown Parsing & Syntax Preview  │
│ • Multi-Photo Non-Destructive OCR            │       │ • Executive PDF Memo Export (jsPDF)          │
│ • Offline-First Room SQLite Database         │       │ • Offline-First IndexedDB Local Caching      │
│ • Android Quick Settings Tile & Widget       │       │ • Desktop Keyboard Shortcuts (Ctrl+Enter)    │
└──────────────────────┬───────────────────────┘       └──────────────────────┬───────────────────────┘
                       │                                                      │
                       └───────────────────► ☁️ ◄──────────────────────────────┘
                                    FIREBASE FIRESTORE
                             • Real-time Snapshot Listeners
                             • Two-way Note Sync & Tombstone Deletion
                             • Google Identity Authentication
```

---

## ✨ Key Features & Innovations

### 1. 🔄 Real-Time Two-Way Cloud Synchronization
* **Instant Multi-Device Continuity**: Start a thought on Android during your commute; continue refining or reading it on your desktop Web Studio.
* **Bi-Directional Tombstones**: Deleting a note on either device instantly reconciles and purges it across both web and phone without "zombie note" sync conflicts.
* **Secure Google Authentication**: Seamless device pairing with zero passwords to remember.

### 2. 🌌 Living Optical Glass UI Design System
* **Android (Jetpack Compose)**:
  * **3D Particle Mesh Orb (`GlowingEmberOrb.kt`)**: 960 undulating particle points across 24 latitude rings $\times$ 40 longitude harmonic sample points rendered in pure Compose Canvas.
  * **Translucent Acrylic**: Specular refractive rims, ambient optical caustics, and emerald-to-amber breathing gradients.
* **Web Studio (HTML5 / Modern CSS)**:
  * Frosted glass panels with `backdrop-filter: blur(16px)`, HUD Crimson accents (`#ff3366`), responsive card grids, and interactive audio waveform bars.

### 3. ⚡ Multi-Model AI Routing & Smart Failover
* **Google Gemini 2.5 / 4 Hydrogen**: Flagship sub-second multi-modal intelligence for audio ingestion, image OCR, and structured synthesis.
* **Groq Cloud Llama 3.3 70B Versatile Failover**: Automatic fallback inference when Gemini rate limits or quotas are reached.
* **Multi-Key Quota Rotation**: Store multiple API keys in your personal key pool; ThoughtDrop automatically rotates keys to avoid disruptions.

### 4. 📄 Executive PDF Memo Generator
* Generate branded, publication-ready PDF memos and **Date-Range Health Reports** directly from both the Android App and Web Studio.
* Styled with executive typography, metadata chips, status tags, structured action checklists, and full transcripts.

### 5. 🩺 Health Hub, Lab PDF Analyzer & Ask Health AI (TTS)
* **Multi-PDF & Photo Batch Analysis**: Upload lab reports, glucometer photos, BP monitors, or prescriptions — AI extracts Fasting/PP sugar, HbA1c, blood pressure, biomarkers, and active medicines using the report's actual date.
* **Adaptive Graphical Vitals**: Fasting vs. PP dual-line charts, HbA1c gauge, BP trend graphs, and dynamic condition groups.
* **Ask Health AI + Spoken Reply**: Ask questions by voice or text (respecting your Indian language setting) and hear the answer read aloud via device Text-to-Speech.

### 6. 🔐 AES-256-GCM Encrypted Vault & Recovery Code
* **Zero-Knowledge Local Encryption**: Cards and passwords are encrypted with AES-256-GCM + PBKDF2 using your 4–6 digit Vault PIN (never sent to AI).
* **Tap-to-Reveal + 25s Auto-Hide**: Individual cards/passwords stay masked even when unlocked until you tap to reveal, with sensitive clipboard handling, `FLAG_SECURE`, and on-device Card OCR scanning.
* **One-Time Recovery Code**: Generates a `TD-XXXX-XXXX-XXXX` recovery code on PIN setup so you can safely reset your PIN and re-encrypt your vault if forgotten.

### 7. 💸 Bills, Subscriptions & Receipts Tracker
* **AI Receipt & Quick-Text Parser**: Snap/upload receipt photos or PDFs, or type e.g. `"Netflix 649 monthly"` — AI extracts merchant, amount, currency, category, billing cycle, and next due date.
* **Spending Breakdown & Renewals**: Monthly spend KPIs, category breakdown bar charts, and upcoming subscription renewal tracking synced via Firestore.

### 8. 🌐 Indian Language Support & 1-Tap JSON Backup
* **Auto-Detect & Translate**: Supports Hindi, Tamil, Telugu, Kannada, Malayalam, Marathi, Bengali, Gujarati, Punjabi, and English with an optional English translation toggle.
* **1-Tap Full Data Backup**: Export your notes, health history, bills, and encrypted vault as a portable JSON file from Settings.

### 9. 🔒 100% Private, Local-First & BYOK
* **Zero Telemetry**: No third-party trackers, no ads, no centralized proprietary database parsing your private notes.
* **Bring Your Own Key**: Provide your free API keys directly in Settings.

---

## 🛠️ Languages & Tech Stack

| Layer | Technologies & Frameworks |
| :--- | :--- |
| **Android Application** | **Kotlin 2.0**, **Jetpack Compose**, **Material 3**, AndroidX Lifecycle & ViewModel, Kotlin Coroutines & `StateFlow` |
| **Android Persistence** | **AndroidX Room** (SQLite v11 schema) with migrations & TypeConverters |
| **Security & OCR** | **AES-256-GCM + PBKDF2** Vault Crypto, **BiometricPrompt**, **ML Kit Text Recognition** |
| **Android Audio & Voice** | `MediaRecorder` (AAC/M4A), `MediaPlayer`, `RecognizerIntent`, `TextToSpeech` |
| **Web Studio Frontend** | **JavaScript (ES6+ Modules)**, **HTML5**, **CSS3 (Custom Properties & Glassmorphism)** |
| **Web Persistence & Tools** | **IndexedDB** local store, **jsPDF** (client-side PDF generation), **DOMPurify** |
| **Cloud & Sync** | **Firebase Firestore** (Realtime Snapshots), **Firebase Auth** (Google Identity) |
| **Hosting & CI/CD** | **Cloudflare Pages** (Global Edge CDN), **GitHub Actions** (Automated release builds) |
| **AI Inference APIs** | **Google Gemini Multi-Modal API**, **Groq Cloud API** |

---

## 📱 User Interface Tour

| Component | Android App | Web Studio |
| :--- | :--- | :--- |
| **Quick Capture** | 1-tap 3D Orb, Quick Tile, Home Widget | Large Quick Capture Glass Card (`Ctrl+Enter`) |
| **Note Cards** | Living Glass Cards with specular borders | Neon-bordered glass grid with action toolbars |
| **Audio Inspection** | In-card interactive scrubber waveform | Audio player with duration tracking |
| **Checklist Tasks** | Checkable interactive task checkboxes | Strike-through interactive todo items |
| **PDF Export** | In-app Android PDF document canvas | Direct browser-generated PDF download |
| **Settings** | Native Compose multi-key BYOK modal | Optical dialog with key testing & engine routing |

---

## 🚀 Getting Started

### Option A: Install Android APK (Recommended)
1. Download the latest signed **`ThoughtDrop-v1.1.0-signed.apk`** from [GitHub Releases](https://github.com/MManjul/ThoughtDrop/releases/tag/v1.1.0).
2. Open and install it on your Android phone (Android 8.0+ / API Level 26+).
3. Open **Settings (⚙️)** and enter your free [Google Gemini API Key](https://aistudio.google.com/apikey).

### Option B: Use the Web Studio
1. Visit **[thoughtdrop.pages.dev](https://thoughtdrop.pages.dev)** in any modern desktop or mobile browser.
2. Sign in with Google to enable real-time sync with your Android device.
3. Open **Settings** and add your Gemini or Groq API keys.

---

### Option C: Build from Source

#### 1. Android App
```powershell
# Clone the repository
git clone https://github.com/MManjul/ThoughtDrop.git
cd ThoughtDrop

# Build Debug APK
.\gradlew assembleDebug

# Install directly to phone via ADB
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

#### 2. Web Studio Local Dev
```powershell
# ThoughtDrop Web Studio is pure static ES Modules — no heavy build tools required!
cd web

# Run with any local HTTP server, e.g. python:
python -m http.server 8000
# Open http://localhost:8000
```

---

## 🔑 Multi-Model Configuration (BYOK)

1. Open **Settings (⚙️)** on either Android or Web.
2. **Gemini Key Pool**: Add one or more keys from [Google AI Studio](https://aistudio.google.com/apikey).
3. **Groq Key Pool**: *(Optional)* Add a key from [Groq Console](https://console.groq.com/keys) for instant zero-latency failover.
4. **Choose AI Routing**:
   * **Smart Auto-Failover (Recommended)**: Primary Gemini Hydrogen with instant Groq Llama 3.3 failover.
   * **Google Gemini Native Only**: Direct multi-modal synthesis.
   * **Groq Cloud Only**: Sub-second text reasoning on Groq LPUs.

---

## 📄 License

Distributed under the **MIT License**. See `LICENSE` for more information.

<div align="center">
  <sub>Crafted with passion for high-performance UI & AI continuity by Mayank Manjul. Star ⭐ the repository if you find it helpful!</sub>
</div>
