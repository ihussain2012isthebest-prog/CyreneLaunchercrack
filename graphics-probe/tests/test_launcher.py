#!/usr/bin/env python3
"""Host test of the launcher's input and page logic (tests/launcher/LauncherLogicTest.java)."""
import json
import os
import subprocess
import sys
import tempfile
import zipfile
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
    sources = sorted((ROOT / 'launcher/java').rglob('*.java')) + sorted((ROOT / 'tests/launcher').rglob('*.java'))
    # The launcher JAR embeds the compatibility mod; Play extracts it from the class path.
    subprocess.run([sys.executable, str(ROOT / 'tools/build_launcher.py'),
                    '--boot-jdk', str(BOOT_JDK), '--java22-jdk', str(JAVA22_JDK),
                    '--jars', str(JARS), '--gson', str(GSON)],
                   check=True, stdout=subprocess.DEVNULL)
    compat_jar = ROOT / 'build/launcher/orbis-compat.jar'
    binding_path = 'assets/controlify/controllers/default_bind/dualshock4.json'
    with zipfile.ZipFile(compat_jar) as archive:
        if binding_path not in archive.namelist():
            raise AssertionError(f'{binding_path} was not packaged in orbis-compat.jar')
        bindings = json.loads(archive.read(binding_path))
        defaults = bindings.get('defaults', {})
        expected = {
            'controlify:jump': {'button': 'controlify:button/south'},
            'controlify:sneak': {'button': 'controlify:button/east'},
            'controlify:attack': {'axis': 'controlify:axis/right_trigger'},
            'controlify:use': {'axis': 'controlify:axis/left_trigger'},
            'controlify:inventory': {'button': 'controlify:button/north'},
            'controlify:drop': {'button': 'controlify:button/dpad_down'},
            'controlify:change_perspective': {'button': 'controlify:button/dpad_up'},
            'controlify:open_chat': {'button': 'controlify:button/dpad_right'},
            'controlify:show_player_list': {'button': 'controlify:button/touchpad_1'},
            'controlify:pause': {'button': 'controlify:button/start'},
            'controlify:gui_press': {'button': 'controlify:button/south'},
            'controlify:gui_back': {'button': 'controlify:button/east'},
        }
        for action, binding in expected.items():
            if defaults.get(action) != binding:
                raise AssertionError(f'{action}: expected {binding}, got {defaults.get(action)}')
    touchpad_binding = defaults.get('controlify:show_player_list')
    if touchpad_binding != {'button': 'controlify:button/touchpad_1'}:
        raise AssertionError('DualShock 4 touchpad must use Controlify touchpad_1')
    sdl_gamepad = (ROOT / 'launcher/compat/java22/orbis/compat/sdl/SdlGamepad.java').read_text()
    if '0, 0, 0, 0, 0, 0x100000};' not in sdl_gamepad:
        raise AssertionError('DualShock 4 touchpad bit is not mapped to SDL_GAMEPAD_BUTTON_TOUCHPAD')
    if 'orbis_sdl_gamepad_update' not in sdl_gamepad:
        raise AssertionError('SDL bridge update entry point is not referenced')
    if 'SymbolLookup.libraryLookup(Path.of(explicitLibrary), Arena.global())' not in sdl_gamepad:
        raise AssertionError('SDL bridge does not use the explicit library handle')
    if 'sdlLibrary.find("orbis_sdl_gamepad_update")' not in sdl_gamepad:
        raise AssertionError('SDL bridge does not resolve its update entry point from the selected library')
    if 'SDL controller symbol lookup failed' not in sdl_gamepad:
        raise AssertionError('SDL bridge lookup failure is not reported')
    feed = (ROOT / 'launcher/compat/java/orbis/compat/GamepadFeed.java').read_text()
    if 'Controlify SDL controller tick reached' not in feed:
        raise AssertionError('Controlify SDL tick entry is not reported')
    sdl_mixin = (ROOT / 'launcher/compat/java/orbis/compat/mixin/ControlifySystemSdlMixin.java').read_text()
    if 'dev.isxander.controlify.impl.driver.sdl.SDLNativesLoader' not in sdl_mixin:
        raise AssertionError('Controlify 4 SDL loader target is not configured')
    if 'dev.isxander.sdl.library' not in sdl_mixin or 'org.lwjgl.librarypath' not in sdl_mixin:
        raise AssertionError('Controlify SDL FFM explicit library path is not configured')
    feed_mixin = (ROOT / 'launcher/compat/java/orbis/compat/mixin/ControlifySdlFeedMixin.java').read_text()
    if 'dev.isxander.controlify.impl.controllermanager.SDLControllerBackend' not in feed_mixin or 'pollEvents' not in feed_mixin:
        raise AssertionError('Controlify 4 SDL event polling hook is not configured')
    hints_mixin = (ROOT / 'launcher/compat/java/orbis/compat/mixin/ControlifySdlHintsMixin.java').read_text()
    if 'dev.isxander.sdl.ffm.SdlFfmHints' not in hints_mixin:
        raise AssertionError('Controlify SDL hints FFM compatibility target is not configured')
    for hint in ('SDL_JOYSTICK_GAMEINPUT', 'SDL_JOYSTICK_HIDAPI', 'SDL_JOYSTICK_ENHANCED_REPORTS',
                 'SDL_JOYSTICK_HIDAPI_STEAM', 'SDL_JOYSTICK_ROG_CHAKRAM',
                 'SDL_JOYSTICK_ALLOW_BACKGROUND_EVENTS', 'SDL_JOYSTICK_LINUX_DEADZONES'):
        if f'"{hint}"' not in hints_mixin:
            raise AssertionError(f'Orbis SDL startup does not skip unused Controlify hint {hint}')
    if 'SDL_GAMECONTROLLER_IGNORE_DEVICES' not in hints_mixin or 'result.setReturnValue(true)' not in hints_mixin:
        raise AssertionError('Orbis SDL startup does not skip the optional Steam device filter')
    environment_mixin = (ROOT / 'launcher/compat/java/orbis/compat/mixin/ControlifySdlEnvironmentMixin.java').read_text()
    if 'dev.isxander.sdl.ffm.SdlFfmStdinc' not in environment_mixin:
        raise AssertionError('Controlify SDL environment FFM compatibility target is not configured')
    if 'SDL_GAMECONTROLLER_ALLOW_STEAM_VIRTUAL_GAMEPAD' not in environment_mixin:
        raise AssertionError('Orbis SDL startup does not skip the unused Steam environment cleanup')
    mixin_config = json.loads((ROOT / 'launcher/compat/resources/orbis_compat.mixins.json').read_text())
    for mixin in ('ControlifySdlFeedMixin', 'ControlifySdlHintsMixin',
                  'ControlifySdlEnvironmentMixin', 'ControlifySystemSdlMixin'):
        if mixin not in mixin_config.get('mixins', []):
            raise AssertionError(f'{mixin} is not registered in the compatibility mixin config')
    with tempfile.TemporaryDirectory() as tmp:
        (Path(tmp) / 'orbis/launcher').mkdir(parents=True)
        (Path(tmp) / 'orbis/launcher/orbis-compat.jar').write_bytes((ROOT / 'build/launcher/orbis-compat.jar').read_bytes())
        sourcepath = os.pathsep.join((str(ROOT / 'lwjgl/java'), str(ROOT.parent / 'orbis-java-app/src')))
        subprocess.run([str(JDK / 'javac'), '--release', '17', '-Xlint:all', '-Werror', '-encoding', 'UTF-8',
                        '-cp', classpath, '-sourcepath', sourcepath, '-implicit:class',
                        '-d', tmp, *map(str, sources)], check=True)
        subprocess.run([str(JDK / 'java'), '-cp', f'{tmp}:{classpath}', 'orbis.launcher.LauncherLogicTest',
                        *sys.argv[1:]], check=True)


if __name__ == '__main__':
    main()
