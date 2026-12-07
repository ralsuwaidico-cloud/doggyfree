# Hardware validation checklist (do once with the bike)

Do each step and note PASS or FAIL. After step 4, export the Device Lab report and send it back. It decides what gets verified next.

| # | Step | What you should see | Result |
|---|---|---|---|
| 1 | Install the APK and run the setup wizard | Five green ticks | |
| 2 | Bike parked, Doggyfree open, Device Lab → Phone sensor check | All six phone sensors listed; GPS shows satellites outdoors | |
| 3 | Ignition ON, ELM327 plugged in via the Aprilia cable, assigned and connected | Device Lab: state POLLING, adapter name, protocol (expected ISO 15765-4 CAN) | |
| 4 | Device Lab → supported PIDs | A list of PIDs. **Export the diagnostic report and send it back** | |
| 5 | Start the engine, look at the Road dashboard | RPM and coolant change with no Stale label; compare against the Aprilia dash | |
| 6 | Device Lab → refresh rates | RPM at 3 Hz or more | |
| 7 | Garage → fault codes | Codes match what the Aprilia dash or dealer shows (or "none") | |
| 8 | Turn the ignition off | Countdown appears; after the delay the ride is saved and the service stops | |
| 9 | Turn the ignition on again with "Appear on top" allowed | Dashboard comes to the front; OBD reconnects by itself | |
| 10 | Pair the helmet, play music, then Settings → Test announcement | Voice in the helmet; music ducks and resumes | |
| 11 | Short ride (10 min) | Ride appears in history with route, graphs and statistics | |
| 12 | Phone in direct sun for 10 minutes | Thermal status shown; "polling reduced" if hot; no crash | |
| 13 | Off-road: mark Camp, ride 1 km away | Distance and bearing to Camp are correct | |
| 14 | Rally: ±0.01 on the handlebar remote | Trip changes (only if the remote sends media or volume keys) | |

Not testable in this build: iPhone notifications (companion app not built), tyre sensors, Aprilia-specific data (gear, ABS, TC, riding mode).
