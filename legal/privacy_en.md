# Privacy Policy — PartyPad

*Effective: 2026-12-05. Version 0.1.0.*

> **DRAFT NOTE (owner):** contact channel below is a draft derived from the
> package id (`io.github.alexolvin`). Confirm or replace it before publishing
> this text to `https://alexolvin.github.io/partypad-legal/privacy`.

**PartyPad** ("the app") is an offline photo-grid app for parties
(package `io.github.alexolvin.partypad`). It runs entirely on your device.
This policy explains what the app stores, what (if anything) leaves your
device, and your choices.

## 1. Who we are

PartyPad is an independent hobby project. There is **no company, no account
system and no server** behind it. Contact: <https://github.com/alexolvin>
(GitHub).

## 2. What the app stores — all on your device

The app only stores data you create or select yourself, in the app's private
storage on your phone:

- **Photos you import** (from your gallery or via the system camera): a copy
  is saved into the app's private files (`files/photos/`).
- **Tile labels** you type in the tile editor (name and a "gender" label used
  for demo avatars).
- **References to audio clips you pick** (a content URI, display name,
  duration and the start/end trim you set). The audio files themselves stay
  in your own media library; the app does not copy them.
- **Playback and grid settings** (grid sizes, overlay fade time, loudness
  normalization on/off, app language) and a **loudness-analysis cache** for
  the audio you picked.

## 3. What leaves your device

Nothing is sent to us — the app has **no servers, no analytics, no ads and no
crash-reporting SDK**. Two flows are worth naming explicitly:

- **Android backup / device transfer (your choice, OS-level).** If you have
  enabled Android's "Backup by Google One" or device-to-device transfer, the
  app's database, settings and imported photos are included in that backup,
  i.e. they are stored in **your own** cloud account (your Google Drive) or
  moved to **your** new device by the Android backup service. The app does
  not initiate or receive this transfer; it is a standard OS feature you
  control in system settings.
- **Tips via Google Play Billing.** The app offers optional one-time "tip"
  purchases. Payment is processed entirely by **Google Play**; we never see
  or store your payment method or card data. The app only learns that a tip
  was purchased and consumed. This is why the app declares the
  `INTERNET` and `ACCESS_NETWORK_STATE` permissions — they are used **only**
  for this purchase flow (and the network-state check around playback).

## 4. Camera

Taking a photo with the on-screen camera button launches the **system camera
app**; PartyPad itself holds no camera permission. The captured image is
imported like any other photo (temporary copy lives in cache and is removed).

## 5. Children

The app is intended for users **13 years and older**. It has no social
features: nothing you create is shared with, or visible to, other people.
The app contains no ads and no in-app content beyond your own media.

## 6. Your choices and deletion

- Delete a tile in the tile editor → its imported photo is deleted with it.
- Uninstall the app → **all** app data (database, settings, photos) is
  removed from the device.
- Backup copies remain in your cloud account until you remove them via your
  Android/Google backup settings — the app cannot delete those for you.

## 7. Changes

We may update this policy as the app evolves; the effective date above
changes with it. The published version lives at
<https://alexolvin.github.io/partypad-legal/privacy>.

## 8. Contact

Questions: <https://github.com/alexolvin> (GitHub).