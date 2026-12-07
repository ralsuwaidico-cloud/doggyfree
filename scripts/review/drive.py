#!/usr/bin/env python3
"""
Visual review driver: operates the released Doggyfree APK on an emulator the way a user would
(taps found via the accessibility tree, swipes, typing) and captures screenshots + a screen recording.
No test hooks are used; simulation is switched on through the app's own Device Lab toggle.
"""
import os, re, subprocess, sys, time, xml.etree.ElementTree as ET

PKG = "com.ralsuwaidico.doggyfree"
OUT = "review"
os.makedirs(OUT, exist_ok=True)
LOG = open(os.path.join(OUT, "drive_log.txt"), "w")
n = [0]


def log(*a):
    s = " ".join(str(x) for x in a)
    print(s, flush=True); LOG.write(s + "\n"); LOG.flush()


def adb(*args, check=False, capture=False):
    r = subprocess.run(["adb", *args], capture_output=True)
    return r.stdout if capture else r.returncode


def sh(cmd):
    return subprocess.run(["adb", "shell", cmd], capture_output=True, text=True).stdout


def shot(name, wait=1.5):
    time.sleep(wait)
    n[0] += 1
    fn = os.path.join(OUT, f"{n[0]:03d}_{name}.png")
    with open(fn, "wb") as f:
        f.write(adb("exec-out", "screencap", "-p", capture=True))
    log("SHOT", fn)


def dump():
    for _ in range(3):
        sh("uiautomator dump /sdcard/ui.xml >/dev/null 2>&1")
        x = adb("exec-out", "cat", "/sdcard/ui.xml", capture=True)
        try:
            return ET.fromstring(x)
        except Exception:
            time.sleep(1)
    return None


LAST_PKGS = set()


def in_app():
    root = dump()
    if root is None:
        return False
    return any(nd.get("package") == PKG for nd in root.iter("node"))


def checkables():
    root = dump()
    out = []
    if root is None:
        return out
    for nd in root.iter("node"):
        if nd.get("checkable") == "true":
            b = list(map(int, re.findall(r"\d+", nd.get("bounds", ""))))
            if len(b) == 4:
                out.append(((b[0] + b[2]) // 2, (b[1] + b[3]) // 2, nd.get("checked") == "true"))
    return out


def toggle(label, want=True):
    """Set the switch on the same row as `label` to `want`, scrolling to find it; verifies the result."""
    for _ in range(10):
        hits = [(x, y) for t, x, y, b in nodes() if t == label]
        cks = checkables()
        if hits and cks:
            for hx, hy in reversed(hits):
                near = [c for c in cks if abs(c[1] - hy) < 120]
                if near:
                    cx, cy, on = near[0]
                    if on != want:
                        tap(cx, cy, wait=2)
                    log("TOGGLE", label, want); return True
        scroll_down(0.35)
    log("MISSING toggle", label); return False


def nodes():
    root = dump()
    if root is None:
        return []
    out = []
    for nd in root.iter("node"):
        t = nd.get("text") or nd.get("content-desc") or ""
        b = re.findall(r"\d+", nd.get("bounds", ""))
        if t and len(b) == 4:
            x1, y1, x2, y2 = map(int, b)
            out.append((t, (x1 + x2) // 2, (y1 + y2) // 2, (x1, y1, x2, y2)))
    return out


def find(text, exact=True):
    for t, x, y, b in nodes():
        if (t == text) if exact else (text in t):
            return x, y
    return None


def tap(x, y, wait=1.2):
    sh(f"input tap {x} {y}"); time.sleep(wait)


def size():
    m = re.search(r"(\d+)x(\d+)", sh("wm size").splitlines()[-1])
    w, h = int(m.group(1)), int(m.group(2))
    rot = sh("dumpsys input | grep -m1 SurfaceOrientation")
    if "1" in rot or "3" in rot:
        w, h = h, w
    return w, h


def scroll_down(frac=0.55):
    w, h = size()
    sh(f"input swipe {w//2} {int(h*0.78)} {w//2} {int(h*(0.78-frac))} 400"); time.sleep(1)


def scroll_up(times=6):
    w, h = size()
    for _ in range(times):
        sh(f"input swipe {w//2} {int(h*0.25)} {w//2} {int(h*0.85)} 200")
    time.sleep(1)


def tap_text(text, exact=True, scroll=6, horizontal_row_y=None):
    for i in range(scroll + 1):
        p = find(text, exact)
        if p:
            tap(*p); log("TAP", text); return True
        if horizontal_row_y:
            w, _ = size(); sh(f"input swipe {int(w*0.55)} {horizontal_row_y} {int(w*0.1)} {horizontal_row_y} 500"); time.sleep(0.8)
        else:
            scroll_down(0.4)
    log("MISSING", text)
    return False


def back(times=1):
    for _ in range(times):
        sh("input keyevent BACK"); time.sleep(0.8)


def home():
    for _ in range(8):
        if find("DOGGYFREE"):
            return
        if not in_app():
            sh(f"am start -n {PKG}/.MainActivity"); time.sleep(3); continue
        back()


def go(tile):
    home(); tap_text(tile, scroll=2); time.sleep(1.5)


def set_field(label, value):
    """Tap an outlined text field by its label, clear it and type a value."""
    p = find(label)
    if not p:
        log("MISSING field", label); return
    tap(*p)
    for _ in range(8):
        sh("input keyevent KEYCODE_MOVE_END"); sh("input keyevent KEYCODE_DEL")
    sh(f"input text {value}")
    sh("input keyevent KEYCODE_BACK")  # close keyboard
    time.sleep(0.8)


def chip_tap(name, anchor="‹"):
    y = chip_row_y(anchor) or 200
    w, _ = size()
    for _ in range(4):
        sh(f"input swipe {int(w*0.15)} {y} {int(w*0.6)} {y} 300")
    time.sleep(0.5)
    return tap_text(name, scroll=6, horizontal_row_y=y)


def chip_row_y(anchor):
    for t, x, y, b in nodes():
        if t == anchor:
            return y
    return None


def main():
    # ---------- 1. First launch ----------
    sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(6)
    shot("P_setup_wizard_top")
    scroll_down(); shot("P_setup_wizard_bottom")
    tap_text("Finish", scroll=4)
    shot("P_home")

    # ---------- 2. Screens with no simulation (parked, nothing connected) ----------
    go("Bluetooth devices"); shot("P_bluetooth_slots_1")
    scroll_down(); shot("P_bluetooth_slots_2")
    scroll_up(); tap_text("OBD adapter", scroll=1); shot("P_bluetooth_obd_slot_settings")
    scroll_down(); shot("P_bluetooth_obd_slot_settings_2")
    scroll_down(); shot("P_bluetooth_obd_slot_settings_3")
    tap_text("Scan nearby", scroll=6); shot("P_bluetooth_discovery")
    scroll_down(); shot("P_bluetooth_history")

    go("Garage & diagnostics"); shot("P_garage_1"); scroll_down(); shot("P_garage_2"); scroll_down(); shot("P_garage_3")
    go("Maintenance"); tap_text("Engine oil", scroll=1); shot("P_maintenance_item_open"); scroll_down(); shot("P_maintenance_2")

    go("Dashboard editor"); shot("P_editor_1")
    tap_text("Circular gauge", exact=False, scroll=2); shot("P_editor_widget_selected")
    scroll_down(); shot("P_editor_widget_settings")
    scroll_down(); shot("P_editor_widget_settings_2")
    scroll_down(); shot("P_editor_add_widget")

    go("Phone & helmet"); shot("P_state_helmet_and_iphone_disconnected")
    go("Device Lab"); shot("P_state_motorcycle_disconnected_devicelab")
    go("Sensor library"); shot("P_state_sensors_unavailable")
    # stale: give the phone one GPS fix, then wait past the 4 s staleness limit
    subprocess.run(["adb", "emu", "geo", "fix", "55.70", "24.10", "120"])
    time.sleep(2); toggle("Only sensors reporting now", True); time.sleep(1)
    shot("P_state_gps_fresh")
    time.sleep(8); shot("P_state_gps_stale", wait=0.5)

    go("Settings & automation"); shot("P_settings_1"); scroll_down(); shot("P_settings_2"); scroll_down(); shot("P_settings_3"); scroll_down(); shot("P_settings_4")

    # ---------- 3. Warning limits: lower coolant limits so the simulated engine crosses them ----------
    go("Settings & automation"); tap_text("Warning limits", scroll=6); shot("P_warning_limits_before")
    scroll_up(); set_field("105", "80"); scroll_up(); set_field("112", "88"); scroll_up()
    shot("P_warning_limits_coolant_set_80_88")

    # ---------- 4. Simulation on (through the app's own Device Lab switch) ----------
    go("Device Lab"); toggle("Simulation mode", True); time.sleep(3)
    shot("P_devicelab_simulation_on"); scroll_up()
    if not find("SIMULATION MODE", exact=False):
        log("WARNING simulation banner not visible")
    shot("P_devicelab_live_rates")

    # ---------- 5. Ride 1 recorded while touring the 9 dashboards ----------
    home(); tap_text("RIDE", scroll=0); time.sleep(2)
    tap_text("● Rec", scroll=0)
    names = ["Road", "Desert", "Off-road", "Rally", "Touring", "Engine monitoring", "Navigation", "Minimal", "My dashboard"]
    for nm in names:
        chip_tap(nm); shot("P_dashboard_" + nm.replace(" ", "_").replace("-", ""), wait=3)
    # second page of Road dashboard
    chip_tap("Road"); w, h = size(); sh(f"input swipe {int(w*0.85)} {h//2} {int(w*0.15)} {h//2} 300"); shot("P_dashboard_Road_page2", wait=2)
    time.sleep(20)
    tap_text("■ Stop", scroll=0); shot("P_dashboard_ride1_stopped")

    # ---------- 6. Live performance graphs ----------
    go("Performance"); time.sleep(4)
    tap_text("Throttle · RPM · speed · est. power", scroll=10); scroll_up(); shot("P_graph_throttle_rpm_speed_hp", wait=4)
    scroll_down(0.45); shot("P_graph_throttle_rpm_speed_hp_stats")
    tap_text("Coolant · load · RPM · throttle", scroll=10); scroll_up(); shot("P_graph_coolant_load_rpm_throttle", wait=4)
    tap_text("Own scales", scroll=1)
    # single coolant graph with warning/critical bands
    for nm in ["Engine load (%)", "Engine RPM (rpm)", "Throttle position (%)"]:
        p = find(nm)
        if p:
            # the ✕ button sits at the right end of the same row
            row = [b for t, x, y, b in nodes() if t == "✕" and abs(y - p[1]) < 60]
            if row: tap((row[0][0] + row[0][2]) // 2, (row[0][1] + row[0][3]) // 2)
    tap_text("5 min", scroll=0); scroll_up(); shot("P_graph_coolant_limits_shaded_zones_critical", wait=6)
    scroll_down(0.4); shot("P_graph_coolant_stats")
    tap_text("+ Add sensor", scroll=4); shot("P_graph_add_sensor_picker")
    tap_text("Estimated lean angle (°)", exact=False, scroll=6) or tap_text("Estimated lean angle", exact=False, scroll=4)
    tap_text("Save as preset", scroll=4); scroll_down(); shot("P_graph_custom_preset_saved")
    home(); shot("P_home_with_live_warning_status")
    tap_text("RIDE", scroll=0); time.sleep(2)
    chip_tap("Engine monitoring"); shot("P_live_warning_on_dashboard", wait=3)
    scroll_down(); shot("P_live_warning_on_dashboard_2")

    # ---------- 7. Navigation screens ----------
    go("Road"); shot("P_road_1"); scroll_down(); shot("P_road_2"); scroll_down(); shot("P_road_3")
    go("Off-road"); shot("P_offroad_1"); scroll_down(); shot("P_offroad_2"); scroll_down(); shot("P_offroad_3"); scroll_down(); shot("P_offroad_4"); scroll_down(); shot("P_offroad_5")
    go("Off-road"); scroll_down(1.2); tap_text("Camp", scroll=3); shot("P_offroad_camp_marked")
    go("Rally"); tap_text("CAP = current heading", scroll=2); scroll_up(); shot("P_rally_1"); scroll_down(); shot("P_rally_2")

    # ---------- 8. Two more rides for history ----------
    for i, secs in [(2, 40), (3, 25)]:
        home(); tap_text("RIDE", scroll=0); time.sleep(2); tap_text("● Rec", scroll=0); time.sleep(secs); tap_text("■ Stop", scroll=0)

    # ---------- 9. Historical data ----------
    go("Ride history"); toggle("Show simulation rides", True); scroll_up(); shot("P_history_list")
    scroll_down(); shot("P_history_list_2")
    scroll_up()
    p = [(t, x, y) for t, x, y, b in nodes() if t.startswith("Ride ") and t != "Ride history"]
    if p: tap(p[0][1], p[0][2])
    shot("P_ride_summary", wait=2)
    scroll_down(); shot("P_ride_route_and_graph")
    tap_text("▶ Play route", scroll=0); time.sleep(5); shot("P_ride_playback")
    scroll_down(); shot("P_ride_cursor_values")
    tap_text("Engine coolant temperature", exact=False, scroll=0) or tap_text("ecu.coolant", scroll=2)
    scroll_down(); shot("P_ride_sensor_chips_events")
    scroll_down(); shot("P_ride_events_edit_export")
    back()
    scroll_up()
    comp = [(x, y) for t, x, y, b in nodes() if t == "Compare"]
    for c in comp[:3]:
        tap(*c)
    shot("P_history_compare_selected")
    tap_text("Compare", exact=False, scroll=0) if not find("Compare 3 rides") else tap_text("Compare 3 rides", scroll=0)
    shot("P_ride_comparison", wait=2)
    back()
    go("Garage & diagnostics"); scroll_down(); scroll_down(); shot("P_diagnostics_warning_history_health")
    go("Settings & automation"); tap_text("Warning limits", scroll=6); scroll_down(2.0); shot("P_warning_history")

    # ---------- 10. Appearance modes ----------
    for mode, tag in [("Daylight (high contrast)", "daylight"), ("Night", "night"), ("Red night", "red_night")]:
        go("Settings & automation"); y = chip_row_y("Keep screen on"); w, hh = size()
        row = (chip_row_y("Automatic") or chip_row_y("Daylight (high contrast)") or chip_row_y("Night") or chip_row_y("Red night") or (y - 120 if y else 300))
        tap_text(mode, scroll=4, horizontal_row_y=row)
        home(); tap_text("RIDE", scroll=0); time.sleep(2)
        chip_tap("Road"); shot(f"P_mode_{tag}_dashboard", wait=3)
        go("Performance"); tap_text("Coolant · load · RPM · throttle", scroll=10); scroll_up(); shot(f"P_mode_{tag}_graph", wait=3)
    go("Settings & automation"); row = chip_row_y("Red night") or chip_row_y("Night") or 300; w, hh = size()
    for _ in range(4): sh(f"input swipe {int(w*0.15)} {row} {int(w*0.6)} {row} 300")
    tap_text("Automatic", scroll=2, horizontal_row_y=row)

    # ---------- 11. Landscape (phone mounted horizontally) ----------
    sh("settings put system accelerometer_rotation 0"); sh("settings put system user_rotation 1"); time.sleep(3)
    home(); shot("L_home", wait=2)
    tap_text("RIDE", scroll=0); time.sleep(2)
    for nm in ["Road", "Desert", "Off-road", "Rally", "Engine monitoring", "Minimal"]:
        chip_tap(nm); shot("L_dashboard_" + nm.replace(" ", "_").replace("-", ""), wait=3)
    go("Performance"); tap_text("Throttle · RPM · speed · est. power", scroll=10); scroll_up(); shot("L_graph", wait=4)
    go("Rally"); shot("L_rally"); go("Off-road"); shot("L_offroad"); go("Ride history"); shot("L_history")
    go("Bluetooth devices"); shot("L_bluetooth"); go("Device Lab"); shot("L_devicelab")
    sh("settings put system user_rotation 0"); time.sleep(3)

    # ---------- 12. Short screen recording ----------
    home()
    rec = subprocess.Popen(["adb", "shell", "screenrecord", "--time-limit", "75", "--bit-rate", "6000000", "/sdcard/demo.mp4"])
    time.sleep(2)
    tap_text("RIDE", scroll=0); time.sleep(4)
    w, h = size()
    for nm in ["Road", "Engine monitoring", "Rally", "Off-road"]:
        chip_tap(nm); time.sleep(4)
    go("Performance"); tap_text("Throttle · RPM · speed · est. power", scroll=10); scroll_up(); time.sleep(8)
    go("Rally"); time.sleep(5); go("Ride history"); time.sleep(4); go("Device Lab"); time.sleep(5)
    rec.wait(timeout=120)
    time.sleep(3)
    subprocess.run(["adb", "pull", "/sdcard/demo.mp4", os.path.join(OUT, "demo.mp4")])
    log("DONE", n[0], "screenshots")


if __name__ == "__main__":
    try:
        main()
    except Exception as e:
        import traceback; log("ERROR", traceback.format_exc())
    sys.exit(0)
