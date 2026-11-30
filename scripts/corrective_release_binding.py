"""Exact candidate binding shared by corrective probes; no mutable APK defaults or user credentials."""
from pathlib import Path
import hashlib,json,re
PIN='c94bdfcf4d5a4ce0cfa51809707bf94f9034b1a1a47cd89a2a13e9577845661c'
def bind(apk,path):
    raw=json.loads(Path(path).read_text())
    assert raw['status']=='independent_input_verified_NOT_runtime_pass'
    assert re.fullmatch('[0-9a-f]{40}',raw['source'])
    assert re.fullmatch('[0-9a-f]{64}',raw['apk_sha256'])
    assert raw['certificate_sha256']==PIN and raw['non_debuggable'] is True
    assert raw['version']=='1.10.73' and raw['code']==96 and raw['room']==21
    assert str(raw['signed_run_id']).isdigit() and int(raw['signed_run_id'])>0
    assert hashlib.sha256(Path(apk).read_bytes()).hexdigest()==raw['apk_sha256']
    return raw['source'],raw['apk_sha256']

def assert_badging(raw):
    assert "package: name='com.notessync.app' versionCode='96' versionName='1.10.73'" in raw
    assert 'application-debuggable' not in raw
    assert re.findall(r"(?m)^(?:sdkVersion|minSdkVersion):'(\d+)'$",raw)==['26']
    assert re.findall(r"(?m)^targetSdkVersion:'(\d+)'$",raw)==['35']
    return {'min_sdk':26,'target_sdk':35,'version':'1.10.73','code':96,'non_debuggable':True}
