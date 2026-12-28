# web-shell

An empty Android shell: one Activity with a full-screen WebView and a
JavaScript bridge to Android. All UI and logic live in plain
HTML/CSS/JS files you edit directly on the phone — no recompiling to
change the app. The native side only does what the web platform
cannot: fire Android intents, both plain `startActivity` and
`startActivityForResult`, so the page can open another app (a video
player, a file picker, ...) and get a result back.

No Gradle, no AndroidX, no Android SDK download. Plain Java, three
files, built in Termux with `aapt2`, `javac`, `d8` and `apksigner`.

## The shared folder

On first run the app seeds an example page into its shared folder:

```
/storage/emulated/0/Android/media/com.webshell/
├── index.html    <- the page the WebView loads; edit freely
├── webshell.js   <- the Promise API described below
└── .nomedia
```

This folder is the meeting point between you and the app:

- The app reads and writes it with **no storage permission** — no
  "all files access", no folder picker. It is the app-specific media
  directory (`getExternalMediaDirs()[0]`).
- You can edit the files there from Termux or a file manager, then
  reload the page (`WebShell.reload()` or reopen the app). Subfolders
  for your own JS/CSS/plugins are fine.
- Seeding never overwrites existing files, so your edits are safe.
- **Uninstalling the app deletes the folder.** Keep your page backed
  up or in git somewhere else.

If external storage is unavailable, the app falls back to its
app-specific files directory, and if no `index.html` exists there it
loads the example page embedded in the APK.

## The JS bridge

Include `webshell.js` before your own script:

```html
<script src="webshell.js"></script>
```

It exposes `window.WebShell`:

```js
// Plain intent: resolves once Android accepts it,
// rejects if no app handles it.
await WebShell.startActivity({
  action: "android.intent.action.VIEW",
  data: "https://example.com"
});

// Intent with result: open a video player, get position/duration back.
const r = await WebShell.startActivityForResult({
  action: "android.intent.action.VIEW",
  data: "https://server/video.mp4",
  type: "video/*",
  package: "com.mxtech.videoplayer.pro",
  extras: { title: "Episode 1", position: 0, return_result: true }
});
if (r.resultCode === -1) {           // RESULT_OK
  console.log(r.extras.position, r.extras.duration);
}

WebShell.toast("hello");
WebShell.reload();
WebShell.sharedDir; // "/storage/emulated/0/Android/media/com.webshell"
```

### Intent format

All fields are optional and named after the Android `Intent` API:

| Field        | Meaning                                                        |
|--------------|----------------------------------------------------------------|
| `action`     | e.g. `"android.intent.action.VIEW"`                            |
| `data`       | URI as a string                                                |
| `type`       | MIME type, e.g. `"video/*"`                                    |
| `package`    | restrict to one app's package                                  |
| `component`  | `"com.pkg/.Activity"`, or `{ package, class }`                 |
| `categories` | array of category strings                                      |
| `flags`      | array of flag names (`"GRANT_READ_URI_PERMISSION"`, `"NEW_TASK"`, ...) or numbers |
| `chooser`    | title string; wraps the intent in a chooser dialog             |
| `clipData`   | array of URI strings put in the intent's `ClipData`           |
| `extras`     | object converted to a `Bundle` (below)                         |

Extras types are inferred from the JSON value: string, boolean,
integer (fits in `int` → `int`, bigger → `long` — this matters,
e.g. a player's `position` extra is an `int`), decimal → `double`,
homogeneous array → typed Java array, nested object → nested
`Bundle`. To force a type, wrap the value:
`{ position: { $type: "long", value: 123 } }`. Supported `$type`
values: `int`, `long`, `double`, `float`, `boolean`, `string`,
`uri`, `uriArray`, `uriList`, `stringArray`, `intArray`, `longArray`, `doubleArray`,
`booleanArray`.

To hand a player a playlist of `content://` URIs, put every URI in
`clipData` and add the `GRANT_READ_URI_PERMISSION` flag: the flag
alone only grants the `data` URI, while `ClipData` URIs are granted
too. The list itself usually goes in an extra, e.g.
`video_list: { $type: "uriArray", value: [...] }`.

### Results and errors

`startActivityForResult` resolves with
`{ resultCode, data, type, extras }`, where `data` is a URI string
(or `null`) and `extras` is the result `Bundle` as JSON. Cancelling
**resolves** with `resultCode: 0` — closing a player is a normal
flow, not an error. The promise only rejects on real failures: no
activity handles the intent, or the intent JSON is invalid. Several
`startActivityForResult` calls can be in flight at once. If a result
carries a persistable URI grant (file pickers do), the shell takes
it automatically so the URI stays readable.

Result extras that are `Parcelable`s from another app cannot be
converted; they come back as a string placeholder.

## Security model

The page in the shared folder is your own code, and the shell treats
it that way: it can call the bridge, `fetch` remote sources without
CORS, and read sibling files. The WebView only navigates local
pages — http/https links open in the external browser, so a remote
site never sees the bridge. The flip side: **never load untrusted
HTML in this shell**, it would get the same power. The only
permission in the manifest is `INTERNET`, and cleartext traffic is
allowed so plain-http streams and sources work.

## Build in Termux

```bash
pkg install openjdk-17 ecj aapt2 apksigner d8 zip
./build.sh
cp web-shell.apk /sdcard/Download/
```

Then open `web-shell.apk` in a file manager to install it. First run
shows the example page with buttons exercising the bridge.

Pipeline: `aapt2 link -> javac -> d8 -> apksigner`
(`zipalign` runs too, but only if it happens to be on your PATH; it
is an alignment optimization, not required to install, and Termux
has no `zipalign` package).

Where each piece comes from:

- `android.jar` (compile stub): the Termux `ecj` package
  (`$PREFIX/share/java/android.jar`), a local `./android.jar`, or
  `$ANDROID_JAR`. It only has classes, no resources.
- Framework resources for `aapt2 link`:
  `/system/framework/framework-res.apk` on the device, or a full SDK
  `android.jar` if you have one. This is separate from the compile
  stub because the `ecj` jar has no `resources.arsc` for `aapt2` to
  read manifest attributes from.
- Signing: `apksigner` with a debug keystore generated on first
  build (`debug.keystore`, kept out of git). `jarsigner` is not
  enough here: with targetSdk 34, Android requires a v2 signature.

## Autocomplete without Gradle

Java autocomplete does not need Gradle; the language server (jdtls)
needs to know the source folders and where `android.jar` is. That is
what `.project` + `.classpath` (Eclipse format, read by jdtls in
Neovim) declare. The `.classpath` already points at the Termux
location (`/data/data/com.termux/files/usr/share/java/android.jar`,
from the `ecj` package), so no per-project symlink is needed on the
phone. On a PC that absolute path does not resolve; point the entry
at your SDK `platforms/android-34/android.jar` instead, or drop an
`android.jar` in the project root (the relative entry is kept as
fallback). Keep the jdtls version compatible with your Java runtime:
newer jdtls releases require newer Java.

## Structure

```
.
├── app/src/main/
│   ├── AndroidManifest.xml
│   ├── assets/
│   │   ├── index.html       # example page, seeded on first run
│   │   └── webshell.js      # Promise API over the native bridge
│   └── java/com/webshell/
│       ├── MainActivity.java  # WebView, shared folder, navigation rules
│       ├── JsBridge.java      # WebShellNative object exposed to JS
│       └── IntentCodec.java   # JSON intent <-> Intent/Bundle
├── .classpath               # source folders + android.jar for jdtls
├── .project                 # Eclipse project marker, read by jdtls
├── build.sh                 # the whole pipeline, no Gradle
└── README.md
```

## Limits

- Debug signing only. For a release build, sign with your own
  keystore and keep it out of the repo.
- No dependency management: third-party libraries mean dropping jars
  in and adding them to the `javac`/`d8` classpaths yourself.
- `minSdk` 26, `targetSdk` 34, set in `build.sh`.
- One page, one WebView. Anything richer belongs in your JS.
