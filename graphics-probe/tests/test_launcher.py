#!/usr/bin/env python3
"""Host test of the launcher's input and page logic (tests/launcher/LauncherLogicTest.java)."""
import os
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'tools'))
import launcher_deps  # noqa: E402
BOOT_JDK = Path(os.environ.get('BOOT_JDK', os.environ.get('BOOT_JDK17', '/usr/lib/jvm/java-17-openjdk-amd64')))
JDK = BOOT_JDK / 'bin'
JAVA22_JDK = Path(os.environ.get('BOOT_JDK25', str(ROOT.parent.parent / 'jdk25u/.boot-jdks/jdk-25')))
JARS = Path(os.environ.get('ORBIS_LWJGL_JARS', '/tmp/lwjgl-audit'))
GSON = Path(os.environ.get('ORBIS_GSON_JAR',
                           str(ROOT / 'build/minecraft-1.18.2/libraries/com/google/code/gson/gson/2.8.9/gson-2.8.9.jar')))


def main():
    classpath = ':'.join(str(JARS / name) for name in (
        'lwjgl-3.2.2.jar', 'lwjgl-opengl-3.2.2.jar', 'lwjgl-glfw-3.2.2.jar')) + f':{GSON}'
    classpath += ''.join(':' + str(path) for path in launcher_deps.jars())
    # Keep native classifier JARs off javac's classpath (-Xlint:path -Werror),
    # but include them at runtime so LWJGL can load liblwjgl.so on the Linux CI host.
    runtime_classpath = classpath + ':' + str(JARS / 'lwjgl-3.2.2-natives-linux.jar')
    sources = sorted((ROOT / 'launcher/java').rglob('*.java')) + sorted((ROOT / 'tests/launcher').rglob('*.java'))
    # The launcher JAR embeds the compatibility mod; Play extracts it from the class path.
    subprocess.run([sys.executable, str(ROOT / 'tools/build_launcher.py'),
                    '--boot-jdk', str(BOOT_JDK), '--java22-jdk', str(JAVA22_JDK),
                    '--jars', str(JARS), '--gson', str(GSON)],
                   check=True, stdout=subprocess.DEVNULL)
    with tempfile.TemporaryDirectory() as tmp:
        (Path(tmp) / 'orbis/launcher').mkdir(parents=True)
        (Path(tmp) / 'orbis/launcher/orbis-compat.jar').write_bytes((ROOT / 'build/launcher/orbis-compat.jar').read_bytes())
        sourcepath = os.pathsep.join((str(ROOT / 'lwjgl/java'), str(ROOT.parent / 'orbis-java-app/src')))
        subprocess.run([str(JDK / 'javac'), '--release', '17', '-Xlint:all', '-Werror', '-encoding', 'UTF-8',
                        '-cp', classpath, '-sourcepath', sourcepath, '-implicit:class',
                        '-d', tmp, *map(str, sources)], check=True)
        subprocess.run([str(JDK / 'java'), '-cp', f'{tmp}:{runtime_classpath}', 'orbis.launcher.LauncherLogicTest',
                        *sys.argv[1:]], check=True)


if __name__ == '__main__':
    main()
