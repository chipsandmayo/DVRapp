# CameraDVR app

Android app for watching your cameras through CameraDVR Server.

**Download:** https://github.com/chipsandmayo/DVRapp/releases/latest/download/CameraDVR.apk

## What it does

- Connects to the server at home or from elsewhere, using whichever address works
- Shows all the cameras you're allowed to see, live. Tap one to fill the screen, and pinch to zoom
- Plays recordings, if the server lets you
- Alerts you when something moves, with a picture, even when the app is closed
- Has green and red switches for turning motion alerts on and off, and for pausing recording, on the DVR
- Uses smaller video on mobile data
- Updates itself from **Settings > Check for updates**

## First use

1. Enter the server's address, shown on the server under **Settings > Connecting from other devices**.
2. Check that the code matches the **App check code** in the same place (needs CameraDVR Server 0.1.1 or later).
3. Sign in with the name and password made for you on the server under **People**.

## Motion alerts

Needs CameraDVR 0.4 on the DVR and CameraDVR Server 0.2. Administrators get alerts once they turn them on in the app.
For anyone else, tick **Gets motion alerts** on the server under **People**. Which cameras send them is set on the DVR.

**Pausing recording** needs CameraDVR 0.6 and CameraDVR Server 0.4. Administrators can do it; for anyone else, tick
**Can pause recording** under **People**.

**Turning alerts on and off** needs CameraDVR 0.5 and CameraDVR Server 0.3. The switch works on the DVR itself, so it applies to
everyone's phone. While alerts are off, a silent red reminder stays on the phone. Administrators can use the switch; for anyone
else, tick **Can turn motion alerts on and off** on the server under **People**.

The phone keeps its own connection to your server, so alerts only arrive while it can reach the server. Away from home that
needs the server's internet address in the app. Android shows a small "Motion alerts are on" notification while this runs.

## Releases

Every change on `main` is built, tested and released by GitHub, as long as the `SIGNING_KEY` secret is set
(repository **Settings > Secrets and variables > Actions**). Keep a copy of that key somewhere safe. Without it,
phones won't accept updates and the app would have to be removed and installed again.
