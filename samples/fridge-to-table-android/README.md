<img src="../fridge-to-table/logo.png" alt="" width="96" height="96">

# Fridge to Table on Android

[Fridge to Table](../fridge-to-table)'s page in an Android app, made with [Capacitor](https://capacitorjs.com). The app
holds the page; the agent and the models still run on your computer, and the app talks to it over the network. In the
app the photos come from the phone's own camera, one at a time, and the spoken request from its microphone.

In a phone's browser the page works as it is (see [On your phone](../fridge-to-table/README.md#on-your-phone)). The app
is for when you would rather have it on the home screen, with the phone's camera screen.

## Build it

You need Node.js 22 or later, a JDK (21 or later), and the Android SDK with platform `android-37.0` and build tools
`36.0.0`. Gradle comes with the project (`gradlew`).

```sh
# 1. Build the page, as for the web app
cd samples/fridge-to-table/web
npm ci && npm run build

# 2. Copy it into the Android project
cd ../../fridge-to-table-android
npm ci
npx cap sync android

# 3. Build the app
cd android
ANDROID_HOME=$HOME/Android/Sdk ./gradlew assembleDebug
```

The app is `android/app/build/outputs/apk/debug/app-debug.apk`, about 9 MB. Build the page and sync again after each
change to the page.

To install it on a phone with USB debugging on:

```sh
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

In a debug build the page logs one line as it starts each run: how long the request field is, whether it holds only
spaces, and whether a voice note is attached. Capacitor passes it to logcat (`adb logcat | grep fridge-to-table`); a
release build logs nothing. In a browser, set `localStorage['fridge-to-table.debug'] = '1'` to see it in the console.

## The server address

The app asks at first launch where Fridge to Table runs. The field starts with `https://<machine>.<tailnet>.ts.net`:
put your computer's Tailscale name and your tailnet's name in place of the parts in `< >`. The app remembers the
address. To change it, tap the server button at the top right.

The app tests the address before it saves it (and on **Test connection**), and says what it found:

- **Fridge to Table answered**: the address is saved, and offered again under "Worked before" (the last five).
- **Nothing answered**: the computer is off or out of reach, or Fridge to Table isn't running.
- **Something answers, but not Fridge to Table**: another server, or a stopped Fridge to Table behind
  `tailscale serve`, which answers for it.
- **The secure connection failed**: the HTTPS server has no certificate for that name, or the phone doesn't trust it.
  Most often the address is the computer's short name, `https://machine`: the phone finds the computer by it, but the
  certificate from `tailscale serve` is for `machine.<tailnet>.ts.net`. The app offers that name to fill in (it can't
  learn the tailnet's name itself).

An address that fails can still be kept with **Save anyway**, for a computer that is off just now.

![The server address screen: an address that worked, nothing answering, another server, a failed secure connection, and a short name](server-address.jpg)

A page can't see why a request failed, so the test asks three ways and reads only which ones got an answer: Fridge to
Table's `GET /api/hello`; the same request without CORS (an answer means another server); and, for an `https://`
address, a plain-HTTP request to its port, which an HTTPS server such as `tailscale serve` answers with an error (an
answer means the server is there and the secure connection failed). When nothing answers a short name at all, a
certificate problem is a guess, and the message says less.

## HTTPS, with Tailscale

Use an HTTPS address. [Tailscale](https://tailscale.com) gives the computer one, reachable from your phone and nobody
else's:

1. Install Tailscale on the computer that runs the sample, and on your phone, signed in to the same tailnet.
2. On the computer, start the sample, then run `tailscale serve --bg 8080`.
3. In the app, give the address `tailscale serve` prints: `https://<machine>.<tailnet>.ts.net`.

The app also takes a plain `http://` address, for a server on your own network without HTTPS, and warns when it is
given one: over plain HTTP, anyone on the network between the phone and the computer can see the photos and
requests. For this the app allows plain HTTP in its network security configuration and lets its page call an `http://`
server; it only ever calls the address you give it.

The sample has no login. Expose it only to your own devices.

## How it works

- `capacitor.config.json` points Capacitor at the built page (`../fridge-to-table/src/main/resources/static`).
- In the app the page is served from Capacitor's origin, `https://localhost`, so its calls to the server are
  cross-origin. The sample admits that origin (and iOS's `capacitor://localhost`) on its `/api/` paths, and no other.
- The page knows it is in the app (`Capacitor.isNativePlatform()`): it then calls the remembered server, takes the
  photo with [`@capacitor/camera`](https://capacitorjs.com/docs/apis/camera), and shows the server address screen. In
  a browser it calls its own origin and uses `<input capture>` for the photo.
- The voice note is recorded by the page, as in a browser. Android asks for the microphone the first time.
- The app asks for the camera, the microphone and the internet, nothing else. (Capacitor also uses
  `MODIFY_AUDIO_SETTINGS` with the microphone, a permission Android grants without asking.)
- Edge to edge: the app draws under the status and navigation bars, and the page keeps its content clear of them. Three
  parts make that work. The page's viewport meta has `viewport-fit=cover`, which says the page handles the insets
  itself; without it Capacitor keeps the whole WebView out from under the bars, and the insets are zero. Capacitor's
  built-in `SystemBars` plugin passes the window's insets to the WebView: on Android System WebView 140 or later, with
  `viewport-fit=cover`, the page fills the screen and `env(safe-area-inset-*)` holds the bars' sizes; on an older
  WebView, which reports them wrongly, Capacitor pads the WebView itself and the insets are zero.
  `capacitor.config.json` sets it to `insetsHandling: "css"`, so it also writes the insets into the page as
  `--safe-area-inset-*`, which Ionic reads before `env()`, and sets them again whenever they change, as when the phone
  moves to another display; `initialViewportFitValueHint: "cover"` saves a jump at launch. Last, the page pads for them:
  Ionic pads the header's toolbar for the top inset and its toolbars and items for the sides, and the page's `app.css`
  pads the content's foot and sides, which Ionic leaves to the page.

`android/` is Capacitor's Android project, as `npx cap add android` made it, with these changes:

- `settings.gradle` makes Capacitor's libraries build with the project's Android Gradle Plugin, 9.5.1.
- `AndroidManifest.xml` asks for the camera and the microphone, and uses `res/xml/network_security_config.xml`.
- `MainActivity` turns on edge to edge (below), and:
  - lets the page play sound without a tap, so the spoken recipe starts by itself when it is ready. Capacitor's bridge
    already sets the WebView so (`setMediaPlaybackRequiresUserGesture(false)`), but as its own default rather than a
    setting in `capacitor.config.json`, which has none for it; the activity says it again, as the page relies on it.
  - takes the phone's back button back a page in the WebView, from the results to the start, as the toolbar's back
    button does, and leaves the app from the start. Ionic follows the back button only through Capacitor's App plugin,
    which the app doesn't otherwise need; without either, Android would leave the app from the results too.
- The launcher icon is the sample's own: an adaptive icon, its fork and leaf (`ic_launcher_foreground`, inside the
  66 dp safe zone) on terracotta (`ic_launcher_background`), with the whole icon at each density for launchers that
  take a plain one. The splash shows it on cream: from Android 12 the system's splash, with the launcher icon
  (`windowSplashScreenAnimatedIcon` in `styles.xml`); before, `drawable/splash.xml`, in place of Capacitor's own
  pictures.
- The Google services plugin and Capacitor's example tests are left out.

The page's tests (`npm test` in `samples/fridge-to-table/web`) cover the app's paths, with Capacitor stood in for,
the edge-to-edge settings and `MainActivity`'s; the page's browser test checks it keeps clear of the bars, given insets. The
sample's `mvn verify` checks which origins may call the API. Gradle is not part of the Maven build.
