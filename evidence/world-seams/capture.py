"""Read-only capture of the owner/caller sources used for OrthLib W0/W1 decisions."""
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[2]
RIVEN = Path('<riven>')
CUBATURE = RIVEN / 'dev/CubicChunks'
OUT = Path(__file__).with_name('source-20261106.json')

def git(root, *args):
    return subprocess.check_output(['git', '-C', str(root), *args], text=True).strip()

def identity(root):
    return {'path': str(root), 'head': git(root, 'rev-parse', 'HEAD'),
            'status': git(root, 'status', '--porcelain=v1', '--untracked-files=normal')}

def record(path):
    data = path.read_bytes()
    return {'path': str(path), 'bytes': len(data), 'sha256': hashlib.sha256(data).hexdigest()}

sources = {
    'riven': ['src/main/java/cc/orthrus/riven/RivenCommand.java',
              'src/main/java/cc/orthrus/riven/FirstAnimals.java', 'docs/RUNTIME.md', 'dev/cc.lock.json'],
    'cubature': [
        'CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/ICubeProvider.java',
        'CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/ICube.java',
        'CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/IMinMaxHeight.java',
        'src/main/java/io/github/opencubicchunks/cubicchunks/core/server/CubeProviderServer.java',
        'src/main/java/io/github/opencubicchunks/cubicchunks/core/client/CubeProviderClient.java',
        'src/main/java/io/github/opencubicchunks/cubicchunks/core/world/cube/Cube.java',
        'src/main/java/io/github/opencubicchunks/cubicchunks/core/world/cube/BlankCube.java',
        'src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinWorld.java',
        'src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinWorld_HeightLimits.java',
        'src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/selectable/common/MixinWorld_CollisionCheck.java',
        'src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/MixinPathNavigateGround.java',
        'src/main/java/io/github/opencubicchunks/cubicchunks/core/compat/distanthorizons/CubicChunkSnapshot.java',
        'src/main/java/io/github/opencubicchunks/cubicchunks/core/server/delivery/DeferredArrivals.java',
        'src/main/java/io/github/opencubicchunks/cubicchunks/core/server/PlayerCubeMap.java',
        'src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinNetHandlerPlayServer_DeferredArrival.java',
        'src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/vanillaclient/MixinNetHandlerPlayServer.java',
    ],
}
roots = {'riven': RIVEN, 'cubature': CUBATURE}
before = {name: identity(path) for name, path in roots.items()}
files = {name: [record(roots[name] / relative) | {'relativePath': relative} for relative in relatives]
         for name, relatives in sources.items()}
lock = json.loads((RIVEN / 'dev/cc.lock.json').read_text(encoding='utf-8'))
artifact = RIVEN / lock['artifact']
source_archive = RIVEN / lock['sourcesArtifact']
assert record(artifact)['sha256'] == lock['sha256']
assert record(source_archive)['sha256'] == lock['sourcesSha256']
with zipfile.ZipFile(artifact) as z:
    versions = sorted(set((int.from_bytes(z.read(n)[6:8], 'big'), int.from_bytes(z.read(n)[4:6], 'big'))
                          for n in z.namelist() if n.endswith('.class')))
source_matches = []
with zipfile.ZipFile(source_archive) as z:
    for row in files['cubature']:
        suffix = row['relativePath'].split('/src/main/java/', 1)[-1]
        if suffix.startswith('src/main/java/'):
            suffix = suffix.removeprefix('src/main/java/')
        entry = next((name for name in z.namelist() if name == suffix), None)
        actual = Path(row['path']).read_bytes().replace(b'\r\n', b'\n')
        match = entry is not None and z.read(entry).replace(b'\r\n', b'\n') == actual
        source_matches.append({'source': row['relativePath'], 'archiveEntry': entry,
                               'matchesIgnoringLineEndings': match})
after = {name: identity(path) for name, path in roots.items()}
assert before == after, 'Owner/caller worktree changed during capture'
for records in files.values():
    for row in records:
        assert record(Path(row['path']))['sha256'] == row['sha256'], row['path']
result = {'schema': 1, 'capturedAtUtc': datetime.now(timezone.utc).isoformat(),
          'scope': 'Read-only source and artifact inventory; no runtime qualification',
          'repositories': before, 'sourceFiles': files,
          'artifact': record(artifact) | {'classfileVersions': versions},
          'sourcesArtifact': record(source_archive), 'sourcesMatches': source_matches,
          'orthlibTarget': record(ROOT / 'verification/platform.json'),
          'gates': {'w1Demand': 'confirmed: RivenCommand.trees complete loaded footprint',
                    'w2Candidate': 'Cubature MixinPathNavigateGround bounded vertical support search',
                    'ownerNativeOnOrthlibTarget': 'incomplete',
                    'w3OwnerCompletion': 'incomplete: no request token/application/ACK callback or Riven adopter',
                    'u1ConsumerGap': 'not established'},
          'nativeLaunchPerformed': False, 'ownerSourcesChanged': False}
with OUT.open('x', encoding='utf-8') as stream:
    stream.write(json.dumps(result, indent=2) + '\n')
print(json.dumps({'evidence': str(OUT), 'owner': before, 'sourceMatches': sum(row['matchesIgnoringLineEndings'] for row in source_matches),
                  'sourceCount': len(source_matches)}))
