# Scanner

An Android app that lists the Wi-Fi networks, Bluetooth devices and cell towers around you, and explains the numbers: who made a
device, whether its address is random and how it changes, which protocol it speaks, channels, bands, carriers and signal.

It needs Android 13 or newer, and **has no internet permission**: what it finds stays on the phone. It stores each thing once, with
its best and worst signal and how often it was seen, but no times and no places.

**Download:** `scanner.apk` under [Releases](https://github.com/swalker2600/scanner/releases). It's signed with the certificate whose SHA-256 is
`6eb84d22ebda01c8010561c05b50342116c9759bccaee48000ca4cd9c922bd73`.

It was only tested on one phone so far, a Pixel 7a. Please open an issue if something doesn't work on yours.

## Without root

Press Start and allow the permissions. Android counts Wi-Fi networks and cell towers as location data, so they need the *precise
location* permission, and Location must be on. Scanner never asks for your position. You can also refuse: Bluetooth still works.

Android lets an app look for Wi-Fi only about every 30 seconds. To look more often, switch off "Wi-Fi scan throttling" in the
developer options.

## With root

Tick "Use root" and allow Scanner in your root app (in Magisk: Superuser, plus button). It then asks as Android's shell. That works with
Location off, needs no location permission, and looks every few seconds. The cell tower part uses an internal interface of Android, and
was only tested on a Pixel 7a with GrapheneOS (Android 16). If it doesn't work on your phone, switch off "Use root".

## Good to know

- The screen stays on while it scans, because Android stops Bluetooth scans while it's off.
- Android leaves out some Bluetooth beacons, because Scanner promises not to use Bluetooth to find your location.
- "random (fixed)", "random (paired)" and "random (changes)" are what the device claims: the same address until it restarts, one that
  changes and that only paired devices recognize, or one that changes and nobody recognizes. Before Android 15 it's a guess.
- "Protocol" is the company whose message format a device uses. It doesn't prove who made the device.
- Carrier names are only included for the USA, Canada and Mexico. Other carriers show their number.
- **Your list is private.** Anybody can look up Wi-Fi addresses and tower numbers, so it says where you were. Be careful with screenshots.

## Where the towers are (optional)

Scanner can show the place of each tower, and how far apart the towers are when the phone changes from one to another. For that it needs a
list of towers, which isn't included:

1. Get a free account at [OpenCelliD](https://opencellid.org), and download the file of your mobile country code in the phone's browser.
   For example `262.csv.gz` for Germany. The USA has several, 310 and 311 are the most used.
2. In Scanner, tap "Tower list", "Choose file", and pick it. You can pick several, and add more later.

The whole country is on the phone, so nobody learns which towers you look up. The places are estimates from other people's phones, and some
towers are missing. The changes of tower are kept in memory only. The data is from OpenCelliD, under CC BY-SA 4.0.

With a computer and USB debugging, `./get-towers.sh 310 311` does the same: it asks for your access token, downloads, converts and sends.

## Build

No Gradle and no libraries, only the JDK (17 or newer) and the Android SDK with platform 36 and build-tools:

    ANDROID_HOME=~/Android/Sdk ./build.sh
    adb install scanner.apk

## Sources of the lists

- `lists/makers.txt`: the IEEE's address prefixes, from systemd's hardware database (`makers.py`)
- `lists/companies.txt`: Bluetooth company numbers, from Google's Bumble, Apache License 2.0 (`makers.py`)
- `NameLists.java`: carriers and LTE bands, from the Android Open Source Project, Apache License 2.0 (`names.py`)

The code is under the GPL v3, see `LICENSE`.
