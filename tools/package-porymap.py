#!/usr/bin/env python3
"""Build a self-contained Windows x64 app from a clean build/classes.

Run python tools/package-porymap.py upstream.zip Porymap3D-Windows-x64.zip
after compiling the fork with tools/build-porymap.py. On Windows, use
python tools/package-porymap.py --native dist to generate the Windows image
using the installed JDK 17 instead. For the ZIP build, the only donor files
are the stock jpackage launcher and Java runtime. No upstream editor JAR,
updater script, or game dump is copied. The input is pinned to

https://github.com/hdent1232/CTRMap-F5/releases/download/v1.0.5/CTRMap-F5-1.0.5-windows-x64.zip
"""

import argparse
import hashlib
import io
import subprocess
import sys
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]
DONOR_SHA = 'a27826aba83446be4ec90114af669121a080e23203e9e9fb9e6f0009d58cfafd'
MAIN = 'ctrmap.CtrmapMainframe'
NAME = 'Porymap3D'
LIBS = ('flatlaf-3.6.2.jar', 'gluegen-rt.jar', 'jogl-all.jar',
        'gluegen-rt-natives-windows-amd64.jar', 'jogl-all-natives-windows-amd64.jar')
PRACTICE = ('DemoMap', 'Scratch', 'FakeGameFiles')


def put(archive, name, data):
    entry = ZipInfo(name, (2026, 12, 13, 0, 0, 0))
    entry.create_system = 0
    entry.external_attr = 32
    entry.compress_type = ZIP_STORED if name.endswith('.jar') else ZIP_DEFLATED
    archive.writestr(entry, data)


def build_jar():
    classes = ROOT / 'build/classes'
    entrypoint = classes / 'ctrmap/CtrmapMainframe.class'
    entry = entrypoint.read_bytes()
    if any(token in entry for token in (b'ctrmap/update/UpdateUI', b'runApply', b'startAppImageApply')):
        raise SystemExit('Build still references the upstream release updater. Rebuild the fork first.')
    data = io.BytesIO()
    with ZipFile(data, 'w') as jar:
        put(jar, 'META-INF/MANIFEST.MF', (
            'Manifest-Version: 1.0\r\n'
            f'Main-Class: {MAIN}\r\n'
            f'Implementation-Title: {NAME}\r\n'
            'Class-Path: ' + '\r\n  '.join('lib/' + lib for lib in LIBS) + '\r\n\r\n'
        ).encode('ascii'))
        for file in sorted(classes.rglob('*.class')):
            name = file.relative_to(classes).as_posix()
            if name.startswith('ctrmap/tools/'):
                continue
            # The practice map reuses the temporary in-memory game fixture.
            if name.startswith('ctrmap/tests/') and file.stem.split('$')[0] not in PRACTICE:
                continue
            if file.stem.endswith('Test') and '$' not in file.stem:
                raise SystemExit(f'Unrecognized test in distribution: {name}')
            content = file.read_bytes()
            if content[:4] != bytes.fromhex('cafebabe') or int.from_bytes(content[6:8], 'big') > 61:
                raise SystemExit(f'{name} cannot run on the bundled Java 17 runtime')
            put(jar, name, content)
        put(jar, 'ctrmap/resources/porymap_animation.py', (ROOT / 'tools/porymap_animation.py').read_bytes())
        for file in sorted((ROOT / 'src/ctrmap/resources').rglob('*')):
            if file.is_file() and file.suffix != '.java':
                put(jar, file.relative_to(ROOT / 'src').as_posix(), file.read_bytes())
    with ZipFile(data) as app:
        if app.testzip():
            raise SystemExit('Editor JAR failed CRC verification')
        for name in ('ctrmap/CtrmapMainframe.class', 'ctrmap/resources/DefaultTileset.mets',
                     'ctrmap/resources/OrasTileset.mets', 'ctrmap/resources/oras_terrain.tsv',
                     'ctrmap/resources/porymap_animation.py', 'ctrmap/resources/trainer-slots.tsv',
                     'ctrmap/humaninterface/AnimationStudio.class', 'ctrmap/resources/version.properties', *(f'ctrmap/tests/{s}.class' for s in PRACTICE)):
            app.getinfo(name)
    return data.getvalue()


def documentation(add, launcher):
    guide = (ROOT / 'PORYMAP3D.md').read_text(encoding='utf-8-sig')
    add('QUICKSTART.md', guide.encode('utf-8'))
    add('START-HERE.txt', guide.replace('\n', '\r\n').encode('utf-8-sig'))
    add('blender/porymap_animation.py', (ROOT / 'tools/porymap_animation.py').read_bytes())
    add('LICENSE', (ROOT / 'LICENSE').read_bytes())
    add('docs/ORAS-PALETTE.md', (ROOT / 'docs/ORAS-PALETTE.md').read_bytes())
    add('docs/CTRMap-F5-QUICKSTART.md', (ROOT / 'QUICKSTART.md').read_bytes())
    for lib in ('jogl', 'gluegen'):
        notice = lib + '-LICENSE.txt'
        add('docs/' + notice, (ROOT / 'tools/porymap-licenses' / notice).read_bytes())
    with ZipFile(ROOT / 'lib' / LIBS[0]) as flatlaf:
        add('docs/flatlaf-LICENSE.txt', flatlaf.read('META-INF/LICENSE'))
    add('docs/COMPONENTS.txt', (
        'Porymap3D is a modified build of CTRMap-F5 1.0.5 under GPLv3.\r\n'
        'Consult START-HERE.txt for the changes. Distribute it with its corresponding source.\r\n'
        'Release base\r\n'
        'https://github.com/hdent1232/CTRMap-F5/releases/tag/v1.0.5\r\n'
        f'{launcher}\r\n'
        'Original project by HelloOO7. CTRMap-F5 by hdent1232 and contributors.\r\n'
        'See LICENSE and runtime/legal for license terms.\r\n\r\n'
        'FlatLaf 3.6.2 by FormDev Software GmbH\r\n'
        'https://github.com/JFormDesigner/FlatLaf/tree/3.6.2\r\n'
        'JogAmp JOGL and GlueGen 2.6.0 by the JogAmp Community\r\n'
        'https://github.com/sgothel/jogl/tree/f5964604d3e940c07c3e6af884f06b4eceb08dd4\r\n'
        'https://github.com/sgothel/gluegen/tree/c06493e448332ace78721f5dfc3718c863783a12\r\n'
    ).encode('utf-8'))


def native_image(destination):
    """Generate our own launcher and runtime on a Windows build machine."""
    if sys.platform != 'win32':
        raise SystemExit('Native Windows packaging requires Windows and JDK 17 x64.')
    image = destination / NAME
    if image.exists():
        raise SystemExit(f'Choose a destination without an existing {image.name} folder.')
    destination.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory() as tmp:
        inputs = Path(tmp)
        (inputs / 'lib').mkdir()
        (inputs / f'{NAME}.jar').write_bytes(build_jar())
        for lib in LIBS:
            (inputs / 'lib' / lib).write_bytes((ROOT / 'lib' / lib).read_bytes())
        subprocess.run([
            'jpackage', '--type', 'app-image', '--name', NAME,
            '--input', inputs, '--dest', destination,
            '--main-jar', NAME + '.jar', '--main-class', MAIN,
            '--icon', ROOT / 'ctrmap.ico', '--java-options', '-Xmx1024m',
            '--add-modules', 'java.base,java.desktop,java.logging,java.management,java.prefs,jdk.crypto.ec,jdk.unsupported',
        ], check=True)

    def add(name, data):
        file = image / name
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_bytes(data)

    documentation(add, 'The Windows launcher and runtime were built with jpackage from JDK 17.')
    for file in (f'{NAME}.exe', f'app/{NAME}.cfg', f'app/{NAME}.jar', 'runtime/bin/server/jvm.dll',
                 'runtime/lib/modules', *(f'app/lib/{lib}' for lib in LIBS)):
        if not (image / file).is_file():
            raise SystemExit(f'Incomplete app image. Missing {file}')
    print('Windows app image:', image)


def write_package(output, donor):
    jar = build_jar()
    config = [
        '[Application]', f'app.classpath=$APPDIR\\{NAME}.jar', f'app.mainclass={MAIN}',
        *(f'app.classpath=$APPDIR\\lib\\{lib}' for lib in LIBS),
        '', '[JavaOptions]', 'java-options=-Xmx1024m', ''
    ]
    with ZipFile(output, 'w') as archive:
        def add(name, data):
            put(archive, f'{NAME}/{name}', data)

        for item in donor.infolist():
            if item.filename.startswith('CTRMap-F5/runtime/') and not item.is_dir():
                add(item.filename.split('/', 1)[1], donor.read(item))
        add(f'{NAME}.exe', donor.read('CTRMap-F5/CTRMap-F5.exe'))
        add(f'app/{NAME}.cfg', '\r\n'.join(config).encode('ascii'))
        add(f'app/{NAME}.jar', jar)
        for lib in LIBS:
            add(f'app/lib/{lib}', (ROOT / 'lib' / lib).read_bytes())
        documentation(add, 'The stock jpackage host retains the upstream icon and file properties.')

    with ZipFile(output) as archive:
        if archive.testzip():
            raise SystemExit('Archive failed CRC verification')
        for name in ('runtime/bin/server/jvm.dll', 'runtime/lib/modules', NAME + '.exe'):
            archive.getinfo(NAME + '/' + name)
        for item in config:
            if item.startswith('app.classpath='):
                archive.getinfo(item.split('=')[1].replace('$APPDIR', NAME + '/app').replace('\\', '/'))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--native', action='store_true', help='Build a Windows app directory using jpackage')
    parser.add_argument('upstream', type=Path, nargs='?')
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    if args.native:
        if args.upstream:
            parser.error('--native takes only an output directory')
        native_image(args.output.resolve())
        return
    if not args.upstream:
        parser.error('Specify the upstream ZIP or use --native')
    if args.upstream.resolve() == args.output.resolve() or args.output.suffix.lower() != '.zip':
        parser.error('Supply a different .zip path for the output')
    base = args.upstream.read_bytes()
    if hashlib.sha256(base).hexdigest() != DONOR_SHA:
        parser.error('Expected the official CTRMap-F5 v1.0.5 Windows x64 ZIP')
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=args.output.parent) as tmp, ZipFile(io.BytesIO(base)) as donor:
        staged = Path(tmp) / 'bundle.zip'
        write_package(staged, donor)
        staged.replace(args.output)
    print(hashlib.sha256(args.output.read_bytes()).hexdigest(), args.output)


if __name__ == '__main__':
    main()
