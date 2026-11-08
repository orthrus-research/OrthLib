"""Capture selected shipped Kirino text source objects without changing the checkout."""
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[2]
REPO = ROOT / 'reference/Cleanroom/module/kirino'
SELECTED = '9d446db2deaa505d5dd66b488a1af8c385ff27de'
HISTORICAL = '4f65c8c010c18c61e7f7ed3ae0fabdb909b77de6'

def git(*args):
    return subprocess.check_output(['git', '-C', str(REPO), *args])

def identity():
    return {'path': str(REPO), 'head': git('rev-parse', 'HEAD').decode().strip(),
            'status': git('status', '--porcelain=v1', '--untracked-files=normal').decode().strip()}

before = identity()
rows = []
for relative in [
    'src/main/java/com/cleanroommc/kirino/ui/simpletext/SimpleTextRuntime.java',
    'src/main/java/com/cleanroommc/kirino/ui/font/McTtfFontManager.java',
    'docs/simpletext/simpletext_usage.md',
    'src/main/java/com/cleanroommc/kirino/KirinoClientCore.java',
]:
    data = git('show', SELECTED + ':' + relative)
    old = git('show', HISTORICAL + ':' + relative)
    rows.append({'path': relative, 'bytes': len(data), 'sha256': hashlib.sha256(data).hexdigest(),
                 'matchesHistoricalObjectExactly': data == old})
assert before == identity(), 'Kirino checkout changed during read-only capture'
result = {'schema': 1, 'capturedAtUtc': datetime.now(timezone.utc).isoformat(),
          'scope': 'Selected commit objects; historical worktree not repointed or modified',
          'repository': before, 'selectedCommit': SELECTED, 'comparisonCommit': HISTORICAL,
          'sourceFiles': rows, 'consumerGap': 'not established', 'nativeQualification': False}
out = Path(__file__).with_name('text-source-20261106.json')
with out.open('x', encoding='utf-8') as stream:
    stream.write(json.dumps(result, indent=2) + '\n')
print(json.dumps({'evidence': str(out), 'repository': before, 'selectedCommit': SELECTED,
                  'files': len(rows)}))
