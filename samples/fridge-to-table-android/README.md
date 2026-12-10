# Fridge to Table on Android

[Fridge to Table](../fridge-to-table)'s page in an Android app, made with [Capacitor](https://capacitorjs.com). The app
holds the page; the agent and the models still run on your computer, and the app talks to it over the network. In the
app the photo comes from the phone's own camera, and the spoken request from its microphone.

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

## The server address

The app asks at first launch where Fridge to Table runs. The field starts with `https://<machine>.<tailnet>.ts.net`:
put your computer's Tailscale name and your tailnet's name in place of the parts in `< >`. The app remembers the
address. To change it, tap the server button at the top right.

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

`android/` is Capacitor's Android project, as `npx cap add android` made it, with these changes:

- `settings.gradle` makes Capacitor's libraries build with the project's Android Gradle Plugin, 9.5.1.
- `AndroidManifest.xml` asks for the camera and the microphone, and uses `res/xml/network_security_config.xml`.
- The Google services plugin and Capacitor's example tests are left out.

The page's tests (`npm test` in `samples/fridge-to-table/web`) cover the app's paths, with Capacitor stood in for. The
sample's `mvn verify` checks which origins may call the API. Gradle is not part of the Maven build.
