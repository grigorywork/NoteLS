"""Exact candidate binding shared by corrective probes; no mutable APK defaults or user credentials."""
from pathlib import Path
import hashlib,json,re
PIN='c94bdfcf4d5a4ce0cfa51809707bf94f9034b1a1a47cd89a2a13e9577845661c'
PROFILES = {
    ("1.10.73", 96): 21,
    ("1.10.74", 97): 22,
    ("1.10.75", 98): 23,
    ("1.10.78", 99): 23,
    ("1.10.79", 100): 23,
    ("1.10.80", 101): 23,
    ("1.10.81", 102): 23,
    ("1.10.82", 103): 23,
    ("1.10.83", 104): 23,
    ("1.10.84", 105): 24,
    ("1.10.85", 106): 24,
    ("1.10.86", 107): 24,
    ("1.10.87", 108): 24,
    ("1.10.88", 109): 24,
    ("1.10.89", 110): 24,
    ("1.10.90", 111): 24,
    ("1.10.91", 112): 24,
    ("1.10.92", 113): 24,
    ("1.10.93", 114): 26,
}
SCHEMA_HASHES = {
    21: "0610c5e174dadda504b83c49ec634110",
    22: "c3583d9124e229d151cff09c8766910b",
    23: "a240c4cfba7417958f7cb407ee917e15",
    24: "7c4c2385042fd946c3e72455511bb032",
    26: "b71981405a3349c561335e713f65fae7",
}


def read_binding(path):
    raw=json.loads(Path(path).read_text())
    assert raw['status']=='independent_input_verified_NOT_runtime_pass'
    assert re.fullmatch('[0-9a-f]{40}',raw['source'])
    assert re.fullmatch('[0-9a-f]{64}',raw['apk_sha256'])
    assert raw['certificate_sha256']==PIN and raw['non_debuggable'] is True
    expected_room = PROFILES.get((raw['version'], raw['code']))
    assert expected_room is not None and raw['room'] == expected_room
    assert str(raw['signed_run_id']).isdigit() and int(raw['signed_run_id'])>0
    return raw


def bind(apk,path):
    raw = read_binding(path)
    assert hashlib.sha256(Path(apk).read_bytes()).hexdigest()==raw['apk_sha256']
    return raw['source'],raw['apk_sha256']

def assert_badging(raw):
    version_codes = re.findall(r"(?m)^package: name='com\.notessync\.app' versionCode='(\d+)' versionName='([\d.]+)'", raw)
    assert len(version_codes) == 1
    code, version = version_codes[0]
    profile = (version, int(code))
    assert profile in PROFILES
    assert 'application-debuggable' not in raw
    assert re.findall(r"(?m)^(?:sdkVersion|minSdkVersion):'(\d+)'$",raw)==['26']
    assert re.findall(r"(?m)^targetSdkVersion:'(\d+)'$",raw)==['35']
    return {'min_sdk': 26, 'target_sdk': 35, 'version': version, 'code': int(code),
            'room': PROFILES[profile], 'non_debuggable': True}


def require_schema(connection, expected_room=None):
    version = connection.execute('PRAGMA user_version').fetchone()[0]
    assert version in SCHEMA_HASHES and (expected_room is None or expected_room == version)
    assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()[0] == SCHEMA_HASHES[version]
