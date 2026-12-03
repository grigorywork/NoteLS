"""Measure a sequence of checks without counting setup or gaps between them."""

from collections import Counter
from datetime import datetime, timezone
import json
from pathlib import Path
import time


def utc():
    return datetime.now(timezone.utc).isoformat(timespec='milliseconds')


def measure(cases, budget_ns, output, source, scope, interval_ns=60_000_000_000):
    total_ns = 0
    interval_start = utc()
    interval_end = interval_start
    interval_active_ns = 0
    interval_counts = Counter()
    exceptions = {}
    path = Path(output)
    with path.open('x') as log:
        def flush():
            record = {
                'scope': scope, 'source': source, 'started_at_utc': interval_start, 'ended_at_utc': interval_end,
                'active_ns': interval_active_ns, 'total_active_ns': total_ns, 'outcomes': dict(interval_counts),
                'example_failures': exceptions,
            }
            log.write(json.dumps(record, ensure_ascii=False) + '\n')
            log.flush()

        for label, seed, check in cases:
            started_ns = time.monotonic_ns()
            try:
                outcome = check()
            except AssertionError as error:
                outcome = 'failed'
                exceptions.setdefault(label, {'seed': seed, 'message': str(error)})
            elapsed_ns = time.monotonic_ns() - started_ns
            interval_end = utc()
            total_ns += elapsed_ns
            interval_active_ns += elapsed_ns
            interval_counts[f'{label}:{outcome}'] += 1
            if interval_active_ns >= interval_ns or total_ns >= budget_ns:
                flush()
                if total_ns >= budget_ns:
                    return total_ns
                interval_start = utc()
                interval_active_ns = 0
                interval_counts.clear()
                exceptions.clear()
        if interval_active_ns:
            flush()
    return total_ns
