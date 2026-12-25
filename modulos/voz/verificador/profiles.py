"""PC-only voice templates. Similarity is not proof of liveness or identity."""
import json
import math
import os
import re
import tempfile
from pathlib import Path

DIMENSIONS = 192

def unit(values):
    values = [float(x) for x in values]
    if len(values) != DIMENSIONS or not all(math.isfinite(x) for x in values):
        raise ValueError('invalid embedding')
    norm = math.sqrt(sum(x*x for x in values))
    if norm < 1e-12:
        raise ValueError('empty embedding')
    return [x/norm for x in values]

class Profiles:
    def __init__(self, directory):
        self.directory = Path(directory)
        self.directory.mkdir(parents=True, exist_ok=True, mode=0o700)
        os.chmod(self.directory, 0o700)

    def path(self, profile):
        if not isinstance(profile, str) or not re.fullmatch(r'[a-zA-Z0-9_-]{1,64}', profile):
            raise ValueError('invalid profile identifier')
        return self.directory / (profile + '.json')

    def enroll(self, profile, embeddings):
        target = self.path(profile)
        if not 8 <= len(embeddings) <= 10:
            raise ValueError('enrollment requires 8 to 10 separate phrases')
        normalized = [unit(x) for x in embeddings]
        template = unit([sum(row[i] for row in normalized)/len(normalized)
                         for i in range(DIMENSIONS)])
        record = dict(model='speechbrain/spkrec-ecapa-voxceleb', dimensions=DIMENSIONS,
                      samples=len(normalized), embedding=template)
        fd, name = tempfile.mkstemp(prefix='.enroll-', dir=self.directory)
        try:
            with os.fdopen(fd, 'w') as stream:
                json.dump(record, stream, allow_nan=False)
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(name, target)
        finally:
            if os.path.exists(name):
                os.unlink(name)
        return {'profile': profile, 'samples': len(normalized)}

    def verify(self, embedding, threshold=None):
        query = unit(embedding)
        if threshold is not None and (not math.isfinite(threshold) or not -1 <= threshold <= 1):
            raise ValueError('invalid threshold')
        scores = []
        for path in sorted(self.directory.glob('*.json')):
            if path.is_symlink():
                raise ValueError('symlink profile refused')
            record = json.loads(path.read_text())
            if record.get('model') != 'speechbrain/spkrec-ecapa-voxceleb':
                raise ValueError('incompatible template model')
            template = unit(record['embedding'])
            score = max(-1., min(1., sum(a*b for a, b in zip(query, template))))
            scores.append({'profile': path.stem, 'similarity': score})
        scores.sort(key=lambda row: row['similarity'], reverse=True)
        # Without a measured threshold, return scores only: never authenticate.
        return {'scores': scores, 'recognized': scores[0]['profile']
                if threshold is not None and scores and scores[0]['similarity'] >= threshold
                else None, 'calibrated_threshold_configured': threshold is not None,
                'replay_protection': False}

    def delete(self, profile):
        self.path(profile).unlink(missing_ok=True)
