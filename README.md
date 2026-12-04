# Soundcoree

A clean 4x2 home screen widget for Soundcore P40i earbuds:

- Switch between **Noise Cancelling**, **Normal** and **Transparency** with one tap
- See battery for the **left bud, right bud and case**
- Tap the battery row or the header to refresh

## Install

1. On your phone, open the [latest release](../../releases/tag/latest) and download **Soundcoree.apk**.
2. Open it and allow installing from your browser if Android asks.
3. Open the Soundcoree app, tap **Allow Bluetooth access**, then **Test connection**.
4. Add the widget: long-press your home screen → Widgets → Soundcoree.

Every change pushed to `main` builds a new APK automatically. Installing it updates the app in place.

## About the battery numbers

The earbuds' own Soundcore connection only reports battery in 5 steps, so those show as `~20%`, `~40%` and so on.
The app also tries to read the exact per-bud numbers Android gets from Google Fast Pair. When it can, they show without the `~`.
The **Test connection** screen shows which sources work on your phone.

## Credits

Bluetooth packet layout from [OpenSCQ30](https://github.com/Oppzippy/OpenSCQ30).
