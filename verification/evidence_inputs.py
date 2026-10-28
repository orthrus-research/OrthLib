"""Shared source enumeration for artifact inspection and consumer execution."""
import hashlib
import json
import subprocess


def source_inputs(root):
    paths = sorted(set(subprocess.check_output(['git', '-C', str(root), 'ls-files', '--cached', '--others',
                                               '--exclude-standard'], text=True).splitlines()))
    return {name: hashlib.sha256((root / name).read_bytes()).hexdigest() for name in paths
            if not name.startswith(('docs/', 'evidence/')) and '__pycache__' not in name.split('/')
            and (root / name).is_file()}


def source_digest(inputs):
    return hashlib.sha256(json.dumps(inputs, sort_keys=True, separators=(',', ':')).encode()).hexdigest()
