# Doggyfree — Installation, setup and riding guide

Version 0.1 · Samsung Galaxy S24 · Aprilia Tuareg 660

## 1. Install the app (Samsung S24)
1. On the phone, open **github.com/ralsuwaidico-cloud/doggyfree/releases**.
2. Tap the newest **Doggyfree-0.1.x.apk** to download it.
3. Open the download. If Android asks, allow **Install unknown apps** for your browser.
4. Later builds install over the top of this one and keep your data (all builds share one signing key).

## 2. First start (setup wizard, about 3 minutes)
The wizard opens on first launch and checks each step with a green tick:
1. **Permissions**: location (GPS, speed), nearby devices (Bluetooth), notifications.
2. **Never sleep**: allow. On the S24, also go to Settings → Battery → Background usage limits → **Never sleeping apps** → add Doggyfree.
3. **Appear on top**: lets the dashboard open by itself when ignition power comes on.
4. **Music & notifications**: Android's notification access, needed to control Spotify, Apple Music and YouTube Music and to show call and message alerts.
5. **OBD adapter**: see section 3.

## 3. Connecting the Aprilia Tuareg 660 (ELM327 v1.5)
- The Tuareg uses Aprilia's own diagnostic connector, under the seat. You need an **Aprilia → 16-pin OBD2 adapter cable** between the bike and the ELM327.
- Ignition ON, engine can be off. Pair the ELM327 in Android Bluetooth (PIN usually **1234** or **0000**).
- In Doggyfree, go to **Bluetooth devices**, open **OBD adapter**, tap **Assign device**, pick the ELM327 from the scan list, then tap **Connect**.
- BLE-only adapters (for example Vgate/Veepeak BLE): turn on **Use BLE** in the slot.
- Open **Device Lab** to see the adapter, the protocol, the supported PIDs, latency and errors. Use **Export diagnostic report** and send the file back: that report confirms what the bike really provides.

**Safety:** every byte sent to the bike passes through a read-only gate. Only adapter set-up commands and OBD services 01/03/07/09/0A are allowed. Clearing codes (04), actuator tests and all UDS write/control services are blocked in code and covered by unit tests. Doggyfree never changes maps, ABS, traction control or riding modes. The bike's own instruments remain authoritative.

## 4. Ignition automation
Wire the phone charger to an **ignition-switched** supply. Doggyfree treats charging power as "ignition on":
- Power on: the service starts, the OBD adapter reconnects, and the dashboard comes to the front if "Appear on top" is allowed.
- Recording starts automatically above 10 km/h, held for 10 seconds (adjustable).
- Power off: a countdown (90 s by default) starts. During it you can tap **Keep running**. When it ends, the ride is saved, OBD polling stops and the service ends.
- After a crash or sudden power loss, the open ride is closed automatically on the next start and marked as recovered.

## 5. Helmet and iPhone
- Pair the helmet (Sena/Cardo) with the S24 for **media** and assign it to **Rider helmet**. Music plays there automatically.
- Warnings are spoken as navigation-guidance audio. Music ducks briefly, and no call link is opened, so your iPhone ↔ helmet phone connection is not taken over. Announcements are skipped during calls.
- Mesh intercom controls are proprietary and not accessible.
- The iPhone can be assigned as a device. iPhone notifications, battery level and destination sharing need the iPhone companion app, which is **not built yet**. For internet, connect the S24 to the iPhone's hotspot in Wi-Fi settings.

## 6. Gaia GPS, Google Maps and Waze
- **Road** screen: type a destination and send it to Google Maps (two-wheeler mode) or Waze. Turn on "split screen" to open the app beside the dashboard. Buttons also open Gaia GPS.
- **Off-road** screen: **Import GPX** (for example a route exported from Gaia), follow it with off-route warnings, reverse it, or **Backtrack** along the current ride. **Send route** shares a GPX file that Gaia GPS can import.
- No Gaia map content is copied and no subscription is bypassed.

## 7. Backup and restore
Settings → **Save backup** writes one JSON file containing settings, dashboards, limits, garage, device slots and graph presets. **Restore** reads it back; restart the app afterwards. Rides can be exported one by one as CSV, JSON or GPX from the ride page.

## 8. Rebuilding
Push to `main` on GitHub. The **Build APK** workflow runs the unit tests, builds the APK and publishes a GitHub Release. Local builds need Android Studio or the Android SDK with Gradle 8.10.2: run `gradle :app:assembleRelease`.
