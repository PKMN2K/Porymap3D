#!/usr/bin/env python3
"""Compile Porymap3D using JDK 17+ and the checked-in libraries.

    python tools/build-porymap.py
    xvfb-run -a -s '-screen 0 1600x1000x24' python3 tools/build-porymap.py --test

The second command also runs the Swing tests. A real desktop works too.
"""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory


ROOT = Path(__file__).resolve().parents[1]
CLASSES = ROOT / 'build/classes'
TESTS = ('DemoMapTest', 'PracticeMapsTest', 'OrasRegionTest', 'LayoutCompilerTest', 'LayoutDesignerTest', 'AnimationStudioTest', 'ZoneLimitPatchTest', 'CodeIpsTest',
         'ZoneBudgetTest', 'MapEventsTest', 'EventSequenceTest', 'UndoHistoryTest', 'EditorSmokeTest')


def run(*cmd, timeout=240):
    print('>', *cmd, flush=True)
    subprocess.run(cmd, check=True, cwd=ROOT, timeout=timeout)


def compile_editor():
    if not (ROOT / 'lib/flatlaf-3.6.2.jar').is_file():
        raise SystemExit('Missing the checked-in FlatLaf library in lib/.')
    # A clean classes folder avoids shipping deleted classes after a rename.
    if CLASSES.exists():
        shutil.rmtree(CLASSES)
    CLASSES.mkdir(parents=True)
    sources = sorted(p.relative_to(ROOT).as_posix() for p in (ROOT / 'src').rglob('*.java'))
    with (ROOT / 'build/porymap-sources.txt').open('w', encoding='utf-8') as args:
        for path in sources:
            print('"' + path + '"', file=args)
    run('javac', '-J-Xmx2048m', '--release', '8', '-encoding', 'UTF-8', '-proc:none',
        '-cp', 'lib/*', '-d', 'build/classes', '@build/porymap-sources.txt')
    shutil.copytree(ROOT / 'src/ctrmap/resources', CLASSES / 'ctrmap/resources',
                    dirs_exist_ok=True, ignore=shutil.ignore_patterns('*.java'))
    shutil.copyfile(ROOT / 'tools/porymap_animation.py', CLASSES / 'ctrmap/resources/porymap_animation.py')
    print(f'Compiled {len(sources)} source files into {CLASSES}', flush=True)


def gui_tests():
    for name in TESTS:
        with TemporaryDirectory(prefix='porymap3d-') as home:
            run('java', '-ea', '-Xmx1024m', '-Djava.awt.headless=false',
                '-Duser.home=' + home, '-Djava.util.prefs.userRoot=' + home,
                '-cp', 'build/classes' + os.pathsep + 'lib/*',
                'ctrmap.tests.' + name, timeout=120)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--test', action='store_true', help='Run the GUI tests after compilation')
    options = parser.parse_args()
    compile_editor()
    if options.test:
        gui_tests()
