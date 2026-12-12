"""Verify the signed archive, binary manifest, compiled resources, and Room DEX."""

from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
import importlib.util
import json
import re
import struct
import subprocess
from zipfile import ZipFile

PIN = "c94bdfcf4d5a4ce0cfa51809707bf94f9034b1a1a47cd89a2a13e9577845661c"

spec = importlib.util.spec_from_file_location('room_dex', Path(__file__).with_name('read-dex-room.py'))
room_dex = importlib.util.module_from_spec(spec)
spec.loader.exec_module(room_dex)


def inspect_native_packaging(path):
    abis = {'armeabi-v7a', 'arm64-v8a', 'x86', 'x86_64'}
    page_size = 16_384
    counts = dict.fromkeys(sorted(abis), 0)
    with ZipFile(path) as archive, path.open('rb') as binary:
        for item in archive.infolist():
            if not item.filename.startswith('lib/') or not item.filename.endswith('.so'):
                continue
            _, abi, _ = item.filename.split('/')
            assert abi in abis
            counts[abi] += 1
            if abi not in {'arm64-v8a', 'x86_64'}:
                continue
            assert item.compress_type == 0
            binary.seek(item.header_offset)
            header = binary.read(30)
            assert header[:4] == b'PK\x03\x04'
            name, extra = struct.unpack_from('<HH', header, 26)
            assert (item.header_offset + 30 + name + extra) % page_size == 0, item.filename
            elf = archive.read(item)
            assert elf[:6] == b'\x7fELF\x02\x01', item.filename
            start = struct.unpack_from('<Q', elf, 32)[0]
            stride, segments = struct.unpack_from('<HH', elf, 54)
            alignments = [
                struct.unpack_from('<Q', elf, offset + 48)[0]
                for offset in range(start, start + stride * segments, stride)
                if struct.unpack_from('<I', elf, offset)[0] == 1
            ]
            assert alignments and all(alignment >= page_size for alignment in alignments), item.filename
    assert all(counts.values()), counts
    return {'native_library_counts_by_abi': counts, 'native_64_bit_libraries_aligned_at_16_kib': True}


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument('zip', type=Path)
    parser.add_argument('metadata', type=Path)
    parser.add_argument('source')
    parser.add_argument('run', type=int)
    parser.add_argument('out', type=Path)
    parser.add_argument('--previous-dex-proof', type=Path)
    parser.add_argument("--repository", type=Path, required=True)
    parser.add_argument("--room-version", type=int, required=True)
    parser.add_argument("--tools", type=Path, required=True)
    args = parser.parse_args()
    assert re.fullmatch(r"[0-9a-f]{40}", args.source), "Expected an exact release source SHA"
    assert args.room_version >= 24
    snapshot = json.loads(args.metadata.read_text())
    bound = snapshot['workflow_run']
    assert not snapshot['expired']
    assert bound['id'] == args.run and bound['head_sha'] == args.source
    assert bound['repository_id'] == bound['head_repository_id'] and bound['head_branch'] == 'main'
    assert snapshot['name'] == 'NoteLS-permanent-signature-' + args.source
    assert args.zip.stat().st_size == snapshot['size_in_bytes']
    zip_sha256 = sha256(args.zip.read_bytes()).hexdigest()
    assert snapshot['digest'] == 'sha256:' + zip_sha256

    args.out.mkdir(exist_ok=True, parents=True)
    with ZipFile(args.zip) as archive:
        names = archive.namelist()
        binary, = [n for n in names if re.fullmatch(r'NoteLS-[\d.]+-code\d+-permanent-signature\.apk', n)]
        assert len(names) == 3 and set(names) == {binary, 'README.txt', 'SHA256SUMS'}
        apk = archive.read(binary)
        apk_sha256 = sha256(apk).hexdigest()
        assert archive.read('SHA256SUMS').decode().strip() == f'{apk_sha256}  {binary}'
        readme = archive.read('README.txt').decode().splitlines()
        assert f'Источник: {args.source}' in readme
        assert f'Сертификат SHA256: {PIN}' in readme
        path = args.out / binary
        path.write_bytes(apk)

    signature = subprocess.check_output(
        [args.tools / 'apksigner', 'verify', '--verbose', '--print-certs', path], text=True
    )
    assert re.findall(r'(?m)^Signer #\d+ certificate SHA-256 digest: (\w+)$', signature) == [PIN]
    assert re.findall(r'(?m)^Number of signers: (\d+)$', signature) == ['1']
    for scheme in (2, 3):
        assert re.search(rf'(?m)^Verified using v{scheme} scheme \(.*\): true$', signature)

    badging = subprocess.check_output([args.tools / 'aapt2', 'dump', 'badging', path], text=True)
    packages = re.findall(r"(?m)^package: name='com\.notessync\.app' versionCode='(\d+)' versionName='([\d.]+)'", badging)
    (code, version), = packages
    code, room = int(code), args.room_version
    assert 'application-debuggable' not in badging
    assert re.findall(r"(?m)^(?:sdkVersion|minSdkVersion):'(\d+)'$", badging) == ['26']
    assert re.findall(r"(?m)^targetSdkVersion:'(\d+)'$", badging) == ['35']
    profile = {'min_sdk': 26, 'target_sdk': 35, 'version': version, 'code': code,
               'room': room, 'non_debuggable': True}
    assert binary == f'NoteLS-{version}-code{code}-permanent-signature.apk'

    def source_file(filename):
        return subprocess.check_output(['git', 'show', f'{args.source}:{filename}'], cwd=args.repository)

    assert source_file('.github/signing-certificate.sha256').decode().strip() == PIN
    gradle = source_file('app/build.gradle.kts').decode()
    assert re.findall(r'(?m)^\s*versionCode\s*=\s*(\d+)\s*$', gradle) == [str(code)]
    assert re.findall(r'(?m)^\s*versionName\s*=\s*"([^"]+)"\s*$', gradle) == [version]
    compiled_resources = subprocess.check_output([args.tools / 'aapt2', 'dump', 'resources', path], text=True)
    assert re.search(r'(?m)^Package name=com\.notessync\.app id=7f$', compiled_resources)
    assert ' string/app_name\n' in compiled_resources
    manifest = subprocess.check_output(
        [args.tools / 'aapt2', 'dump', 'xmltree', path, '--file', 'AndroidManifest.xml'], text=True
    )
    assert 'E: manifest' in manifest
    if code >= 106:
        assert 'mipmap/launcher_gradient' in compiled_resources
        for resource in ('launcher_gradient_background', 'launcher_gradient_foreground'):
            assert 'drawable/' + resource in compiled_resources
        aliases = re.split(r'(?m)^\s+E: activity-alias.*$', manifest)[1:]
        for alias in ('GradientIcon', 'GlassIcon', 'PaperIcon', 'FrostedIcon'):
            matches = [entry for entry in aliases if f'.launcher.{alias}' in entry]
            assert len(matches) == 1, alias
            enabled = re.search(r'android:enabled[^\n]*=(?:\(type 0x12\))?(0x[\da-f]+|true|false)', matches[0])
            assert enabled, matches[0][:700]
            assert (enabled.group(1) not in ('0x0', 'false')) == (alias == 'GradientIcon'), alias

    if code >= 107:
        for name in ('widget_month_calendar', 'widget_month_row', 'widget_day_cell'):
            assert 'layout/' + name in compiled_resources
        assert '.widget.CalendarWidgetProvider' in manifest
        assert '.widget.CalendarWidgetService' not in manifest
    if code >= 108:
        for action in ('android.intent.action.SEND', 'android.intent.action.PROCESS_TEXT'):
            assert action in manifest
        assert 'text/plain' in manifest
    if code >= 109:
        components = re.split(r'(?m)^ {10}E: (?:activity(?:-alias)?|receiver|service|provider)\b[^\n]*', manifest)
        main, = [part for part in components if ':name(0x01010003)="com.notessync.app.MainActivity"' in part]
        assert 'android.intent.action.SEND' not in main and 'android.intent.action.PROCESS_TEXT' not in main
        for alias in ('GradientIcon', 'GlassIcon', 'FrostedIcon', 'PaperIcon'):
            block, = [part for part in components if f'.launcher.{alias}' in part]
            for action in ('MAIN', 'SEND', 'PROCESS_TEXT'):
                assert f'"android.intent.action.{action}"' in block
            assert '"text/plain"' in block
            if code >= 114:
                assert '"android.intent.action.SEND_MULTIPLE"' in block and '"*/*"' in block
            else:
                assert '"text/html"' in block

    schema = args.out / 'room-schema.json'
    schema.write_bytes(source_file(f'app/schemas/com.notessync.app.data.local.AppDatabase/{room}.json'))
    room_proof = room_dex.inspect_room(path, schema)
    tracked_room = json.loads(schema.read_bytes())['database']
    assert room_proof['room_version'] == room and room_proof['room_identity'] == tracked_room['identityHash']
    if args.previous_dex_proof:
        previous = json.loads(args.previous_dex_proof.read_text())
        assert room_proof['dex_sha256'] != previous['dex_sha256']
    native = inspect_native_packaging(path)

    (args.out / 'apksigner.txt').write_text(signature)
    (args.out / 'badging.txt').write_text(badging)
    (args.out / 'manifest.txt').write_text(manifest)
    (args.out / 'resources.txt').write_text(compiled_resources)
    report = {
        'status': 'independent_input_verified_NOT_runtime_pass',
        'source': args.source,
        'signed_run_id': args.run,
        'artifact_id': snapshot['id'],
        'archive_sha256': zip_sha256,
        'archive_bytes': args.zip.stat().st_size,
        'apk_sha256': apk_sha256,
        'certificate_sha256': PIN,
        'apk': binary,
        'package': 'com.notessync.app',
        'verified_schemes': [2, 3],
        **profile,
        **room_proof,
        **native,
    }
    (args.out / 'input.json').write_text(json.dumps(report, indent=2) + '\n')
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    main()
