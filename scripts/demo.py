"""Próba integracji na oznaczonych danych syntetycznych. Uruchom z katalogu PoC."""

import csv
import io
import json
import os
import subprocess
import time
import uuid
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

BASE_URL = os.getenv("DEMO_URL", "http://localhost:8080")
TOPIC = os.getenv("MQTT_WINDOW_TOPIC", "wifi/window")
STREAM = {"sensorId": "demo-" + uuid.uuid4().hex[:8], "bssid": "02:00:00:00:00:01", "channel": 6}
QUERY = urlencode(STREAM)


def window(deauth, disassoc, beacon=48):
    return {
        "schemaVersion": 1,
        "windowId": uuid.uuid4().hex,
        **STREAM,
        "durationMs": 5000,
        "beacon": beacon,
        "deauth": deauth,
        "disassoc": disassoc,
        "retry": 0,
    }


def publish(windows):
    if os.getenv("DEMO_LOCAL_MQTT") == "1":
        command = ["mosquitto_pub"]
    else:
        command = ["docker", "compose", "-f", str(Path(__file__).resolve().parents[1] / "infra/docker-compose.yml"), "exec", "-T", "mosquitto", "mosquitto_pub"]
    subprocess.run(command + ["-t", TOPIC, "-q", "1", "-l"],
                   input="".join((item if isinstance(item, str) else json.dumps(item)) + "\n"
                                 for item in windows),
                   text=True, check=True, timeout=30)


def read_windows(expected):
    for _ in range(30):
        with urlopen(f"{BASE_URL}/api/windows?{QUERY}", timeout=5) as response:
            results = json.load(response)
        if len(results["windows"]) >= expected:
            return results
        time.sleep(0.5)
    raise RuntimeError("Brak okien w API. Sprawdź połączenie backendu z brokerem.")


def api(path, method="GET", body=None, extra=""):
    request = Request(f"{BASE_URL}/api/{path}?{QUERY}{extra}", method=method,
                      data=None if body is None else json.dumps(body).encode(),
                      headers={"Content-Type": "application/json"})
    with urlopen(request, timeout=10) as response:
        return None if response.status == 204 else json.load(response)


def start(name, purpose, scenario, model=None):
    return api("sessions", "POST", {"name": name, "purpose": purpose, "scenario": scenario,
                                   "modelId": model, "note": "Dane syntetyczne"})


def expect_rejection(status, operation):
    try:
        operation()
    except HTTPError as error:
        assert error.code == status, error.code
    else:
        raise AssertionError("Backend przyjął niedozwoloną operację")


def main():
    print(f"Dane syntetyczne · {STREAM['sensorId']}", flush=True)
    first = window(0, 0)
    publish([first])
    assert read_windows(1)["windows"][0]["state"] == "no_model"
    training = start("Zbiór uczący", "training", "normal")
    normal = [window(0, 0) for _ in range(32)]
    publish(normal + [window(0, 0, beacon=0)])
    read_windows(34)
    api(f"sessions/{training}/stop", "POST")
    model = api("models", "POST", extra=f"&sessionId={training}")
    metadata = api("models")[0]
    assert metadata["accepted"] == 32 and metadata["skipped"] == 1
    assert metadata["deauth_scale"] == metadata["disassoc_scale"] == 1
    expect_rejection(400, lambda: start("Błędny scenariusz", "training", "deauth"))
    other = {**STREAM, "sensorId": STREAM["sensorId"] + "-other"}
    payload = {"name":"Inny strumień", "purpose":"evaluation", "scenario":"normal", "modelId":model}
    def start_mismatched():
        req = Request(f"{BASE_URL}/api/sessions?{urlencode(other)}", method="POST",
                      headers={"Content-Type":"application/json"}, data=json.dumps(payload).encode())
        with urlopen(req, timeout=5):
            pass
    expect_rejection(400, start_mismatched)
    calibration = start("Sprawdzenie progu", "calibration", "normal", model)
    expect_rejection(409, lambda: api(f"models/{model}/threshold", "POST", extra="&threshold=8"))
    expect_rejection(409, lambda: api("models", "POST", extra=f"&sessionId={training}"))
    expect_rejection(409, lambda: start("Druga sesja", "training", "normal"))
    publish([window(1, 0)])
    read_windows(35)
    api(f"sessions/{calibration}/stop", "POST")
    model = api(f"models/{model}/threshold", "POST", extra="&threshold=5")
    evaluation = start('Ocena, "seria A"', "evaluation", "deauth", model)
    quiet, boundary, missing = window(0, 0), window(5, 0), window(10, 4, beacon=0)
    invalid = window(1, 1)
    del invalid["deauth"]
    publish([first, normal[0], quiet, boundary, boundary, invalid, "{", missing])
    read_windows(38)
    api(f"sessions/{evaluation}/stop", "POST")
    history = f"&sessionId={evaluation}"
    results = api("windows", extra=history)
    rows = {r["window"]["windowId"]: r for r in results["windows"]}
    assert len(rows) == 3 and rows[quiet["windowId"]]["mlAlert"] is False
    assert rows[boundary["windowId"]]["score"] == 5 and rows[boundary["windowId"]]["mlAlert"] is True
    assert rows[missing["windowId"]]["state"] == "no_beacon" and rows[missing["windowId"]]["mlAlert"] is None
    api(f"models/{model}/threshold", "POST", extra="&threshold=9")
    assert results == api("windows", extra=history)
    summary = api("sessions")[0]
    assert [summary[k] for k in ("total","evaluated","unevaluated","alarms")] == [3,2,1,1]
    def exported(session):
        with urlopen(f"{BASE_URL}/api/sessions/{session}/csv?{QUERY}", timeout=15) as response:
            return list(csv.DictReader(io.StringIO(response.read().decode(), newline="")))

    records = exported(evaluation)
    assert len(records) == 3 and records[0]["name"] == 'Ocena, "seria A"'
    assert records[1]["modelId"] == str(model) and records[1]["scoreThreshold"] == "5.0"
    assert records[2]["score"] == records[2]["mlAlert"] == ""
    training_rows = exported(training)
    assert len(training_rows) == 33
    assert all(not r["score"] and not r["mlAlert"] for r in training_rows)
    assert sum(r["state"] == "training" for r in training_rows) == 32
    if os.getenv("DEMO_LONG") == "1":
        long_session = start("Długi eksport", "evaluation", "normal", model)
        messages = [window(i % 4, 0) for i in range(1001)]
        publish(messages)
        for _ in range(120):
            if api("sessions")[0]["total"] == len(messages):
                break
            time.sleep(.5)
        api(f"sessions/{long_session}/stop", "POST")
        records = exported(long_session)
        assert [r["windowId"] for r in records] == [w["windowId"] for w in messages]
        assert all(float(r["deauthPer5s"]) == w["deauth"] for r,w in zip(records,messages))
        print("OK · 1001 wierszy CSV w kolejności zapisu")
    print(f"OK · sesja {evaluation}, model {model}, 2 ocenione okna i 1 alarm.")


if __name__ == "__main__":
    main()
