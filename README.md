# Call Monitor (Android)

An Android app for salespeople. When a call comes in, it sends the caller's number to a backend API and shows a popup over the call screen:

- **Existing lead:** the lead's details (name, location, parents' names, pipeline, number of calls, last assigned salesperson).
- **New caller:** a "New caller" popup.

The backend is a Django REST Framework service (see [Backend](#backend)).

## How it works

```
Incoming call
   │
   ▼
IncomingCallScreeningService      (started by Android, even if the app is closed)
   │  lets the call ring normally, normalises the number
   ▼
CallerOverlayService              (foreground service)
   │  shows "Checking database…" popup
   │  POST /api/calls/incoming/  ──►  Django backend
   ◄──────────── JSON response ───────────┘
   ▼
Popup: Existing / New / Error      (notification if overlay permission is missing)
```

The call is never blocked or delayed. The app only reads the incoming number through Android's call screening API. It doesn't answer, reject or record calls.

## Features

- Call screening through Android's `CallScreeningService`
- Floating popup with a draggable handle, top/center/bottom position and a close button
- Auto-dismiss after a timeout or when the call ends
- Heads-up notification fallback when the overlay permission is missing
- Local history of recent lookups (last 20)
- In-app test tools: **Test API** (real request) and **Simulate known / new** (sample data, no network)

## Requirements

| Item | Version |
|---|---|
| Android Studio | Recent stable release |
| Min SDK | 29 (Android 10) |
| Target SDK | 37 |
| Language | Kotlin, ViewBinding |
| Libraries | OkHttp, Gson, Kotlin coroutines, Material, AndroidX |
| Device | A real Android phone is recommended; the emulator can simulate calls but screening is less reliable |

## Configuration

The server URL is set at build time and is not editable in the app. Create a `local.properties` file in the project root (it is git-ignored) based on `local.properties.example`:

```properties
api.base.url=https://your-server.example.com/
```

- The URL **must end with a slash**.
- The app calls `<api.base.url>api/calls/incoming/` with `POST`.
- For an emulator talking to a local Django server, use `http://10.0.2.2:8000/` (this needs cleartext HTTP allowed in debug builds).
- Release builds use the production URL set in `app/build.gradle.kts`.

After changing `local.properties`, rebuild the app.

### Access token

Each salesperson has their own token from the backend. In the app's settings, paste the token key into **Access token** and press **Save settings**. The app sends it as:

```
Authorization: Token <key>
```

The backend links the token's user to a salesperson, so every call is logged under the right person.

## Build and run

1. Clone the repo and open it in Android Studio.
2. Create `local.properties` as above and let Gradle sync.
3. Connect a phone with USB debugging enabled (tap **Build number** 7 times, then enable it in Developer options), and press **Run**.
4. Or build an APK with **Build → Build APK(s)** and install it on any Android phone.

## First-time setup on the phone

Open the app and grant everything marked "Missing":

| Permission | Why |
|---|---|
| **Call screening role** | Lets the app receive the incoming number. Choose Call Monitor as the caller ID & spam app. Another app (e.g. Truecaller) may hold this role. |
| **Display over other apps** | Needed to draw the popup over the call screen |
| **Notifications** | Foreground service notification and the fallback alert |
| **Phone state** (optional) | Used to close the popup when the call ends |

Then enter the access token and press **Save settings**.

## Testing

1. **Test API:** enter a valid phone number in the test box and press **Test API**. This sends a real request and **logs a call** in the backend. A lead with that number gives an "Existing" popup, and any other valid number gives "New caller".
2. **Simulate known / new:** shows sample data without calling the API. Use it only to check how the popup looks.
3. **Real call:** call the phone from another phone using a number that is **not saved in the contacts**. Android skips call screening for saved contacts.

## API contract

### Request

```
POST /api/calls/incoming/
Authorization: Token <key>
Content-Type: application/json

{"number": "+919876543210", "phone": "+919876543210"}
```

The same number is sent under both keys. The backend normalises any format (`9876543210`, `09876543210`, `+91 98765 43210`) to `+919876543210`.

### Response: existing lead (`200`)

```json
{
  "exists": true,
  "name": "Rahul K",
  "phone": "+919876543210",
  "email": "rahul@gmail.com",
  "location": "Kollam",
  "father_name": "Suresh K",
  "mother_name": "Latha S",
  "pipeline": "Webinar",
  "call_count": 3,
  "last_assigned_salesperson": "Anjali"
}
```

### Response: unknown number (`200`)

```json
{"exists": false, "phone": "+919111111111"}
```

### How the app reads the response

- The JSON must be **flat**. Nested objects are ignored.
- `name`, `phone` and `email` get their own spots in the popup. Every other field becomes a labelled row (`father_name` shows as "Father Name"), up to **6 rows**.
- `"exists": false`, an empty body or a `404` shows "New caller".
- Any other non-2xx status shows an error popup, using the response's `message` or `error` field.

## Project structure

```
app/src/main/
├── AndroidManifest.xml
└── java/com/example/callmonitor/
    ├── MainActivity.kt                    Settings, permissions, test tools, history
    ├── data/
    │   ├── ApiConfig.kt                   Settings model
    │   ├── CallMonitorPreferences.kt      SharedPreferences storage (settings, history)
    │   ├── CallerApiClient.kt             OkHttp request builder and caller
    │   ├── CallerLookupParser.kt          JSON response → Known / New / Error
    │   └── CallerModels.kt                CallerProfile, CallerLookupResult, history entry
    ├── service/
    │   ├── IncomingCallScreeningService.kt   Entry point for each incoming call
    │   └── CallerOverlayService.kt           API lookup and popup/notification display
    └── util/
        ├── PermissionHelper.kt            Role and permission checks
        └── PhoneNumberFormatter.kt        Basic number cleanup
```

## Troubleshooting

| Symptom | Likely cause |
|---|---|
| Nothing shows on a real call, but **Test API** works | Screening role not granted or held by another app, or the caller is saved in the contacts |
| Notification instead of a popup | Overlay permission missing |
| "Authentication credentials were not provided" / "Invalid token" | Token missing, mistyped or for another server |
| "Cannot reach server host" / "timed out" | Wrong `api.base.url`, server or tunnel not running, or no internet |
| "Invalid phone number" | The test number isn't a valid number |
| Works at first, then stops | Battery saver killed the app: set the app's battery usage to **Unrestricted** |
| Popup never appears on Xiaomi, Oppo, Vivo or Realme phones | Enable **Autostart** and the "pop-up while in background" permission |

## Privacy and security notes

- The app only uses the caller's number. It doesn't read call audio, contacts or messages.
- Plain `http://` is blocked by default on Android. Use HTTPS in production.
- Phone numbers are masked in the backend's logs.
- The access token is stored in the app's private storage. Each salesperson should use their own token so access can be revoked individually.

## Known limitations and next steps

- Android only. iOS doesn't give apps the incoming number.
- Call screening isn't triggered for numbers saved in the phone's contacts.
- Tokens are pasted in by hand. A login screen that calls the backend's token endpoint is the planned improvement.
- The history list is stored on the device only.

## Backend

The Django REST Framework backend (models, `/api/calls/incoming/`, token auth, tests) lives in a separate repository: `<link to backend repo>`.