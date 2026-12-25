"""Offline evaluation of held-out scores; never changes the live threshold."""
import argparse
import json
import math


def evaluate(rows):
    groups = {'genuine': [], 'impostor': [], 'replay': []}
    for row in rows:
        label, score = row['label'], float(row['similarity'])
        if label not in groups or not math.isfinite(score) or not -1 <= score <= 1:
            raise ValueError('invalid labeled score')
        if row.get('used_for_enrollment') is not False:
            raise ValueError('evaluation audio must be held out from enrollment')
        groups[label].append(score)
    if any(len(group) < 5 for group in groups.values()):
        raise ValueError('need at least 5 held-out scores per class')
    # Replay stays separate: ECAPA has no liveness classifier.
    genuine_floor = min(groups['genuine'])
    impostor_ceiling = max(groups['impostor'])
    threshold = (genuine_floor + impostor_ceiling)/2 if genuine_floor > impostor_ceiling else None
    result = {'samples': {name: len(scores) for name, scores in groups.items()},
              'genuine_min': genuine_floor, 'impostor_max': impostor_ceiling,
              'candidate_threshold': threshold,
              'replay_protection': False,
              'warning': 'Small observed dataset only; no population accuracy guarantee.'}
    if threshold is not None:
        result['replay_accepted'] = sum(score >= threshold for score in groups['replay'])
        result['genuine_rejected'] = sum(score < threshold for score in groups['genuine'])
        result['impostor_accepted'] = sum(score >= threshold for score in groups['impostor'])
    else:
        result['warning'] = 'Genuine and impostor scores overlap; no separating threshold.'
    return result

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('scores', help='local JSON array; never enrollment samples')
    args = parser.parse_args()
    with open(args.scores) as stream:
        print(json.dumps(evaluate(json.load(stream)), indent=2, allow_nan=False))
