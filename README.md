# Bondhu (বন্ধু) — Elderly Personal Assistant (Phase 1)

A lightweight, warm, privacy-first Android personal assistant designed for elderly parents and grandparents in **Bengali, English, and Banglish** — built to stay smooth and cool even on **4 GB RAM** phones.

## What's Inside Phase 1

- **Cute animated mascot (`Bondhu`):** Drawn natively in Compose `Canvas` and a tiny floating overlay `View` (no heavy 3D/GIF/Lottie memory overhead). Reacts live to every state: `Idle`, `Listening`, `Thinking`, `Working`, `Speaking`, `Confirming`, and `Error`.
- **Draggable Floating Character:** Turn on **Floating Bondhu** to keep the cute bubble resting on the edge of any app. Tap once to speak!
- **Smart Hybrid Listening (Bengali / English / Banglish):**
  - Tap once to talk, tap **`Done ✓`** anytime for instant response
  - Or let it auto-send after a gentle pause (`Patient 3.5s` default, `Fast 2s`, or `Manual 30s max`) with extra grace time when a sentence sounds unfinished
  - Visual countdown ring around Bondhu's halo before auto-sending
  - Natural barge-in (tap while speaking to interrupt) + follow-up listening after questions
- **Smart Context Coordinator:** Tap again while Bondhu is thinking to either **cancel**, run a **quick offline action in parallel**, or **merge** both thoughts into one combined request.
- **Instant Offline Phone Help (0 internet, 0 API quota):**
  - Volume up / down / mute / unmute
  - Wi-Fi panel, text size / display settings, gallery/photos, camera, WhatsApp, YouTube, Maps, Calculator, Settings
  - Time & date in Bengali/English
  - Medicine & daily reminders (`AlarmManager` notifications + daily repeat + test speech)
  - Emergency Call Family (`Yes / No` confirmation before dialing)
- **Switchable Free AI Router (₹0):**
  - Pluggable free slots for **Gemini**, **Groq**, and **OpenRouter** with automatic fallback if a free rate limit is hit
  - Add free API keys anytime inside PIN-locked **Family Setup → Free AI**
- **Encrypted Offline Family Vault (AES-256-GCM via Android Keystore):**
  - Stores `[FULL_NAME_1]`, `[PHONE_1]`, `[ADDRESS_1]`, `[ADDRESS_2]`, `[EMAIL_1]`, `[AADHAAR_1]`, `[PAN_1]` strictly offline *(never store ATM PINs)*
- **Privacy Gatekeeper + "What Went Online?" Audit Log:**
  - Automatically replaces Vault matches and strips OTP/PIN/CVV/card/Aadhaar/PAN/phone/email patterns *before* any prompt leaves the phone
  - Shows the **exact sanitized text** sent to each AI provider + redaction count
  - One-tap **Offline-Only Mode** switch
- **Hard-blocked package list** prepared for Phases 2–4 (GPay, PhonePe, Paytm, BHIM, bank apps, DigiLocker, password managers)

## Building the APK

Open `BondhuAssistant` in **Android Studio** (or build with Gradle + JDK 17):

```powershell
# Using cached Gradle 8.10.2 (or Android Studio Build -> Build APK(s))
gradle assembleDebug
```

Debug APK output: `app/build/outputs/apk/debug/app-debug.apk`

## First-Time Family Setup

1. Install the APK on the phone and open **Bondhu**.
2. Tap the small gear icon (top right) → create a **4–8 digit Family PIN**.
3. In **General**, set the **Emergency Family Contact** and preferred listening pace (`Patient` recommended).
4. *(Optional for open-ended AI chat)* In **Free AI**, paste a free API key from Google AI Studio (Gemini), Groq, or OpenRouter and tap **Test Connection**.
5. In **Vault**, save family names/phones/addresses so Bondhu replaces them with placeholders before contacting any free AI server.
6. Enable **Floating Bondhu** on the Home screen and grant **Display over other apps** permission.

## Roadmap (Next Phases)

- **Phase 2:** Calls by name, reading incoming WhatsApp & SMS aloud, sending WhatsApp messages/calls with `Yes or No?`, step-by-step Learning Mode
- **Phase 3:** Full AI scam checker for suspicious SMS/WhatsApp/links, allowed-app screenshot reading, safe Vault form-filling with automatic black-box masking on follow-up screenshots
- **Phase 4:** Hard-coded official-source whitelist, gas/electricity/cab flows, 2-card payment engine (no ATM PIN, spending cap, safe OTP helper, family alerts)
- **Phase 5:** Groceries/medicines/food ordering (Cash → small wallet → whitelisted card → family), train ticket helper, multi-family setup
