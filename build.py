#!/usr/bin/env python3
"""Build the API 19 application and ARMv7 audio engine with Android SDK tools."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile


ROOT = Path(__file__).resolve().parent
APP = ROOT / 'app'
API = '19'
TRIPLE = 'armv7a-linux-androideabi' + API
ASSETS = (
    'library/sound-pack.json', 'library/studio-assets.json',
    'library/stock-equipment-overrides.json', 'library/runtime-ui.json',
    'library/runtime-index.json', 'library/catalog-refs.txt', 'images/branding/studio.png',
)


def file_path(path):
    if not path.is_file():
        raise ValueError(f'Missing file: {path}')
    return path


def executable(folder, name):
    suffix = '.exe' if os.name == 'nt' else ''
    return file_path(folder / (name + suffix))


def resolve_tools(args):
    sdk = args.sdk or os.getenv('ANDROID_HOME') or os.getenv('ANDROID_SDK_ROOT')
    if not sdk:
        raise ValueError('Set ANDROID_HOME or pass --sdk.')
    sdk = Path(sdk).resolve()
    platform_jar = file_path(sdk / 'platforms' / ('android-' + API) / 'android.jar')
    if args.build_tools:
        build_tools = args.build_tools.resolve()
    else:
        candidates = [p for p in (sdk / 'build-tools').glob('*')
                      if re.fullmatch(r'\d+\.\d+\.\d+', p.name) and (p / 'lib/d8.jar').is_file()]
        if not candidates:
            raise ValueError('Install Android SDK Build-Tools with aapt2 and D8.')
        build_tools = max(candidates, key=lambda p: tuple(map(int, p.name.split('.'))))
    ndk = args.ndk or os.getenv('ANDROID_NDK_HOME') or sdk / 'ndk' / '25.2.9519653'
    hosts = list((Path(ndk) / 'toolchains/llvm/prebuilt').glob('*/sysroot'))
    if len(hosts) != 1:
        raise ValueError('Select the Android NDK r25c installation for your host with --ndk.')
    jdk = os.getenv('JAVA_HOME')
    java_bin = Path(jdk) / 'bin' if jdk else None
    java = executable(java_bin, 'java') if java_bin else shutil.which('java')
    javac = executable(java_bin, 'javac') if java_bin else shutil.which('javac')
    if not java or not javac:
        raise ValueError('Set JAVA_HOME to a JDK with java and javac.')
    return platform_jar, build_tools, hosts[0].parent, java, javac


def run(*arguments):
    subprocess.run([str(v) for v in arguments], check=True)


def compile_native(toolchain, cc, work):
    compiler = cc or executable(toolchain / 'bin', 'clang')
    lld_bin = toolchain / 'bin' / ('lld' + ('.exe' if os.name == 'nt' else ''))
    if lld_bin.is_file():
        linker_cmd = [lld_bin, '-flavor', 'gnu']
    else:
        linker_cmd = [executable(toolchain / 'bin', 'ld.lld')]
    sysroot = toolchain / 'sysroot'
    lib = sysroot / 'usr/lib/arm-linux-androideabi' / API
    builtins = sorted(toolchain.glob('lib*/clang/*/lib/linux/libclang_rt.builtins-arm-android.a'))
    if len({p.resolve() for p in builtins}) != 1:
        raise ValueError('Cannot identify the NDK ARM builtins. Select NDK r25c.')
    generated = {}
    for unit, entry in [('asd_dsp', 'lib/armeabi-v7a/libasd_dsp.so'),
                        ('cpu_owner', 'assets/helpers/asd-cpu-owner'),
                        ('mixer_owner', 'assets/helpers/asd-mixer-owner')]:
        dsp = unit == 'asd_dsp'
        flags = (['-O3', '-mfpu=neon', '-mfloat-abi=softfp', '-ffp-contract=off',
                  '-fPIC', '-fstack-protector-strong'] if dsp else ['-O2', '-fPIE'])
        if unit == 'cpu_owner':
            flags.append('-D_GNU_SOURCE')
        obj = work / (unit + '.o')
        target = work / unit
        run(compiler, '--target=' + TRIPLE, '--sysroot=' + str(sysroot), '-std=c11',
            *flags, '-Wall', '-Wextra', '-Werror', '-c', APP / 'native' / (unit + '.c'), '-o', obj)
        if dsp:
            run(*linker_cmd, '-shared', '-z', 'defs', '-z', 'relro', '-z', 'now',
                '--hash-style=sysv', '-soname', 'libasd_dsp.so', obj, builtins[0],
                '--exclude-libs=ALL', '-L' + str(lib), '-lm', '-lc', '-o', target)
        else:
            run(*linker_cmd, '-pie', '--dynamic-linker', '/system/bin/linker',
                lib / 'crtbegin_dynamic.o', obj, builtins[0], '-L' + str(lib), '-lc',
                lib / 'crtend_android.o', '-o', target)
        generated[entry] = target.read_bytes()
        if not dsp:
            generated[entry + '.sha256'] = (hashlib.sha256(generated[entry]).hexdigest() + '\n').encode()
    return generated


def embedded_assets(assets):
    payload = {'assets/' + name: file_path(assets / name).read_bytes() for name in ASSETS}
    migration = assets / 'library/catalog-migration.json'
    if migration.is_file():
        payload['assets/library/catalog-migration.json'] = migration.read_bytes()
    index = json.loads(payload['assets/library/runtime-index.json'])
    for profile in index['profiles']:
        name = profile['detailAsset']
        if not re.fullmatch(r'library/profile-details/[0-9a-f]{64}\.json', name):
            raise ValueError(f'Unexpected profile detail path: {name}')
        raw = file_path(assets / name).read_bytes()
        if hashlib.sha256(raw).hexdigest() != profile['detailSha256']:
            raise ValueError(f'Profile detail digest mismatch: {name}')
        payload['assets/' + name] = raw
    return payload


def build(args, output, work):
    platform, tools, toolchain, java, javac = resolve_tools(args)
    assets = args.assets
    if assets is None:
        demo_dir = work / 'demo'
        run(sys.executable, ROOT / 'demo/generate.py', '--output', demo_dir)
        assets = demo_dir / 'assets'
    payload = embedded_assets(assets)
    payload.update(compile_native(toolchain, args.cc, work))
    classes = work / 'classes'
    classes.mkdir()
    # javac argument files avoid host command-line limits in long checkout paths.
    sources = sorted((APP / 'src').rglob('*.java'))
    source_list = work / 'sources.txt'
    source_list.write_text(''.join('"' + p.as_posix().replace('"', '\\"') + '"\n'
                                   for p in sources), encoding='utf-8')
    run(javac, '-J-Dfile.encoding=UTF-8', '-encoding', 'UTF-8', '-g:none', '-source', '8', '-target', '8',
        '-bootclasspath', platform, '-d', classes, '@' + str(source_list))
    # One archive input avoids long command lines when dexing nested classes.
    compiled = work / 'compiled.jar'
    with zipfile.ZipFile(compiled, 'w') as jar:
        for cls in sorted(classes.rglob('*.class')):
            jar.write(cls, cls.relative_to(classes).as_posix())
    run(java, '-cp', file_path(tools / 'lib/d8.jar'), 'com.android.tools.r8.D8',
        '--release', '--min-api', API, '--lib', platform, '--output', work, compiled)
    payload['classes.dex'] = (work / 'classes.dex').read_bytes()
    base = work / 'resources.apk'
    aapt = executable(tools, 'aapt2')
    run(aapt, 'link', '-I', platform, '--manifest', APP / 'AndroidManifest.xml',
        '--min-sdk-version', API, '--target-sdk-version', API, '-o', base)
    with zipfile.ZipFile(base) as z:
        for name in z.namelist():
            payload[name] = z.read(name)
    unsigned = work / 'Studio-unsigned.apk'
    with zipfile.ZipFile(unsigned, 'w') as apk:
        for name, raw in sorted(payload.items()):
            entry = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            entry.compress_type = zipfile.ZIP_DEFLATED
            apk.writestr(entry, raw)
    with zipfile.ZipFile(unsigned) as apk:
        if apk.testzip() or set(apk.namelist()) != set(payload):
            raise ValueError('APK integrity check failed.')
    run(aapt, 'dump', 'badging', unsigned)
    if args.assets is None:
        for pack in sorted((demo_dir / 'packs').iterdir()):
            destination = output.parent / 'packs' / pack.name
            destination.parent.mkdir(parents=True, exist_ok=True)
            pack.chmod(0o644)
            os.replace(pack, destination)
    os.replace(unsigned, output)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, default=ROOT / 'build/Studio-unsigned.apk')
    parser.add_argument('--sdk', type=Path, help='Android SDK root (default: ANDROID_HOME)')
    parser.add_argument('--build-tools', type=Path, help='SDK Build-Tools directory')
    parser.add_argument('--ndk', type=Path, help='Android NDK r25c installation')
    parser.add_argument('--cc', type=Path, help='Optional equivalent Clang cross-compiler')
    parser.add_argument('--assets', type=Path, help='Use an external matching embedded assets directory')
    args = parser.parse_args()
    output = args.output.resolve()
    if output.suffix.lower() != '.apk':
        parser.error('--output must name an APK')
    output.parent.mkdir(parents=True, exist_ok=True)
    try:
        with tempfile.TemporaryDirectory(prefix='.studio-build-', dir=output.parent) as temporary:
            build(args, output, Path(temporary))
    except (ValueError, KeyError, OSError, subprocess.CalledProcessError) as error:
        parser.exit(1, f'Build failed: {error}\n')
    print(f'Unsigned APK: {output}')


if __name__ == '__main__':
    main()
