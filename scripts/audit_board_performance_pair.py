"""Compare exact baseline and candidate Board loads on one disposable Android runtime."""

import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys

import release_settings_gc_probe as ui


def summarize(base, candidate):
    fields = ('open_board', 'compare_six_notebooks')
    for key in ('api', 'fixture', 'viewport_px', 'viewport_density_dpi', 'includes_adb_and_hierarchy_capture_time'):
        assert base[key] == candidate[key], (key, base[key], candidate[key])
    assert base['status'] == candidate['status'] == 'success'
    assert base['includes_adb_and_hierarchy_capture_time'] is True
    measurements = {}
    for field in fields:
        before, after = base[field], candidate[field]
        assert len(before['action_to_observation_ms']) == len(after['action_to_observation_ms']) == 5
        assert before['median_ms'] > 0 and after['median_ms'] > 0
        measurements[field] = {'before_ms': before['median_ms'], 'after_ms': after['median_ms'],
                               'median_change_pct': round(100 * (after['median_ms'] / before['median_ms'] - 1), 2),
                               'before_pss_kib': before['median_pss_kib'], 'after_pss_kib': after['median_pss_kib']}
    return {'status': 'success', 'api': base['api'], 'fixture': base['fixture'], 'viewport_px': base['viewport_px'],
            'baseline_apk_sha256': base['apk_sha256'], 'candidate_apk_sha256': candidate['apk_sha256'],
            'first_board_before_ms': base['first_board_action_to_observation_ms'],
            'first_board_after_ms': candidate['first_board_action_to_observation_ms'],
            'measurements': measurements, 'includes_adb_and_hierarchy_capture_time': True,
            'physical_device': False, 'pss_depends_on_process_and_gc_state': True}


def exercise(apk, schema, output):
    probe = Path(__file__).with_name('audit_board_load_reproducible_probe.py')
    subprocess.run([sys.executable, str(probe), '--apk', str(apk), '--schema-json', str(schema),
                    '--output', str(output)], check=True)
    report = json.loads((output / 'board-load-result.json').read_text())
    assert hashlib.sha256(apk.read_bytes()).hexdigest() == report['apk_sha256']
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--baseline', type=Path, required=True)
    parser.add_argument('--candidate', type=Path, required=True)
    parser.add_argument('--baseline-schema', type=Path, required=True)
    parser.add_argument('--candidate-schema', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--reverse', action='store_true', help='Install the candidate before the baseline for an order cross-check.')
    args = parser.parse_args()
    ui.root_device()
    args.output.mkdir(parents=True, exist_ok=True)
    runs = [('baseline', args.baseline, args.baseline_schema), ('candidate', args.candidate, args.candidate_schema)]
    if args.reverse:
        runs.reverse()
    results = {}
    for name, apk, schema in runs:
        # Distinct diagnostic APKs may have unrelated debug certificates.
        installed = ui.adb('shell', 'pm', 'list', 'packages', ui.PACKAGE).splitlines()
        if 'package:' + ui.PACKAGE in installed:
            assert 'Success' in ui.adb('uninstall', ui.PACKAGE)
        results[name] = exercise(apk, schema, args.output / name)
    result = summarize(results['baseline'], results['candidate'])
    result['order'] = [name for name, _, _ in runs]
    (args.output / 'board-performance-pair-result.json').write_text(json.dumps(result, indent=2) + '\n')
    print(json.dumps(result))


if __name__ == '__main__':
    main()
