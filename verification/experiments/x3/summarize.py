"""Summarize retained JMH rows without treating noise as an optimization result."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import statistics

HERE = Path(__file__).resolve().parent


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def summarize(run):
    evidence = HERE / 'evidence' / run
    raw_path = evidence / 'jmh.json'
    rows = json.loads(raw_path.read_text())
    summaries = []
    lookup = {}
    for row in rows:
        metric = row['primaryMetric']
        samples = [sample for fork in metric['rawData'] for sample in fork]
        name = row['benchmark'].rsplit('.', 1)[-1]
        allocation = row['secondaryMetrics']['gc.alloc.rate.norm']['score']
        item = {'workload': name, 'entries': int(row['params']['entries']),
                'kind': row['params']['kind'], 'nsPerOperation': metric['score'],
                'jmhError': metric['scoreError'], 'confidenceInterval': metric['scoreConfidence'],
                'relativeError': metric['scoreError'] / metric['score'],
                'allocatedBytesPerOperation': allocation,
                'forkMeanScores': [statistics.mean(fork) for fork in metric['rawData']],
                'iterationScoreMedian': statistics.median(samples), 'iterationScoreMin': min(samples),
                'iterationScoreMax': max(samples), 'sampleCount': len(samples)}
        summaries.append(item)
        lookup[(name, item['entries'], item['kind'])] = item
    comparisons = []
    for name in sorted({row['workload'] for row in summaries}):
        for entries in (16, 4096):
            eager = lookup[(name, entries, 'EAGER')]
            cached = lookup[(name, entries, 'CACHED')]
            lazy = lookup[(name, entries, 'LAZY')]
            ordinary = min((eager, cached), key=lambda row: row['nsPerOperation'])
            bounded_noise = max(lazy['relativeError'], ordinary['relativeError']) <= 0.2
            disjoint_benefit = lazy['confidenceInterval'][1] < ordinary['confidenceInterval'][0]
            benefit = lazy['nsPerOperation'] <= ordinary['nsPerOperation'] * 0.9
            comparisons.append({'workload': name, 'entries': entries,
                                'bestOrdinary': ordinary['kind'],
                                'lazyOverBestOrdinary': lazy['nsPerOperation'] / ordinary['nsPerOperation'],
                                'eligibleTenPercentBenefit': bounded_noise and disjoint_benefit and benefit,
                                'noiseWithinTwentyPercent': bounded_noise,
                                'benefitIntervalsDisjoint': disjoint_benefit})
    gates = []
    for entries in (16, 4096):
        combined_lazy = lookup[('generationAndFirstRead', entries, 'LAZY')]
        combined_cached = lookup[('generationAndFirstRead', entries, 'CACHED')]
        warm_lazy = lookup[('warmRead', entries, 'LAZY')]
        warm_ordinary = min((lookup[('warmRead', entries, 'EAGER')], lookup[('warmRead', entries, 'CACHED')]),
                            key=lambda row: row['nsPerOperation'])
        first_use_pass = combined_lazy['nsPerOperation'] <= combined_cached['nsPerOperation'] * 1.2
        warm_pass = not (warm_lazy['nsPerOperation'] > warm_ordinary['nsPerOperation'] * 1.2
                        and warm_lazy['nsPerOperation'] > warm_ordinary['nsPerOperation'] + 1)
        bounded_noise = max(row['relativeError'] for row in
                            (combined_lazy, combined_cached, warm_lazy, warm_ordinary)) <= 0.2
        generation_benefits = [row['workload'] for row in comparisons if row['entries'] == entries
                               and row['workload'] in ('unusedGeneration', 'generationAndFirstRead', 'tenPercentUse')
                               and row['eligibleTenPercentBenefit']]
        gates.append({'entries': entries,
                      'totalFirstUseWithinTwentyPercentOfCached': first_use_pass,
                      'totalFirstUseLazyOverCached': combined_lazy['nsPerOperation'] / combined_cached['nsPerOperation'],
                      'warmWithinRegisteredRegressionLimit': warm_pass,
                      'warmLazyMinusBestOrdinaryNs': warm_lazy['nsPerOperation'] - warm_ordinary['nsPerOperation'],
                      'warmLazyOverBestOrdinary': warm_lazy['nsPerOperation'] / warm_ordinary['nsPerOperation'],
                      'gateMeasurementNoiseWithinTwentyPercent': bounded_noise,
                      'eligibleGenerationWorkloadBenefits': generation_benefits,
                      'cpuCandidateMeetsAllRegisteredGates': bool(generation_benefits) and first_use_pass
                                                           and warm_pass and bounded_noise})
    result = {'schema': 1, 'run': run, 'analyzedAtUtc': datetime.now(timezone.utc).isoformat(),
              'analysisSourceSha256': sha(Path(__file__)), 'jmhSha256': sha(raw_path),
              'rows': summaries, 'comparisons': comparisons, 'selectionGates': gates,
              'interpretation': 'Iteration distributions are averages, not per-call latency percentiles. '
                                'firstRead excludes construction from timing; use generationAndFirstRead for total cost. '
                                'No production/native adoption follows automatically.'}
    (evidence / 'analysis.json').write_text(json.dumps(result, indent=2) + '\n')
    print('workload,entries,kind,ns/op,error,B/op')
    for row in summaries:
        print(f"{row['workload']},{row['entries']},{row['kind']},{row['nsPerOperation']:.3f},"
              f"{row['jmhError']:.3f},{row['allocatedBytesPerOperation']:.3f}")
    print(json.dumps({'perCaseBenefitOnly': [row for row in comparisons if row['eligibleTenPercentBenefit']],
                      'selectionGates': gates}))


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--run', required=True)
    summarize(parser.parse_args().run)
