"""Move one module's files out of :composeApp: `move.py <module> <dir>`.

Every Kotlin file `check.py --module <module>` lists under composeApp/src/{jvmMain,jvmTest}/kotlin/<path> is moved with
`git mv` to <dir>/src/{jvmMain,jvmTest}/kotlin/<path>. Packages stay as they are. Run from the repository root.
"""
import os
import subprocess
import sys

module, dest = sys.argv[1], sys.argv[2].rstrip('/')
here = os.path.dirname(os.path.abspath(__file__))
listed = subprocess.run(
    [sys.executable, '-I', os.path.join(here, 'check.py'), '--module', module],
    check=True, capture_output=True, text=True,
).stdout.split()
moved = 0
for path in listed:
    if not path.startswith('composeApp/src/'):
        continue
    target = dest + path[len('composeApp'):]
    os.makedirs(os.path.dirname(target), exist_ok=True)
    subprocess.run(['git', 'mv', path, target], check=True)
    moved += 1
print(f'{module}: moved {moved} files to {dest}')
