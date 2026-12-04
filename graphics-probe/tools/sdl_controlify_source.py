"""Pin the SDL source revision used by Controlify's FFM bindings.

The SDL port repository still carries its original 3.4.12 recipe. This integration
feeds that recipe the exact upstream SDL commit Controlify targets, without dirtying
the independently pinned sdl-orbis repository.
"""
import hashlib
import os
import re
import subprocess
import tempfile
from pathlib import Path


SDL_REPOSITORY = "https://github.com/libsdl-org/SDL.git"
SDL_REVISION = "fda4ece2775c80faf42e548c1631b4dd91b74469"
CONTROLIFY_REQUIRED_SYMBOLS = (
    "SDL_GamepadHasCapSense",
    "SDL_GetAudioDeviceProperties",
    "SDL_GetGamepadCapSense",
    "SDL_GetJoystickSensorData",
    "SDL_GetJoystickSensorDataRate",
    "SDL_GetNumProperties",
    "SDL_JoystickHasSensor",
    "SDL_JoystickSensorEnabled",
    "SDL_SetJoystickSensorEnabled",
    "SDL_TryLockJoysticks",
)


def _git(directory, *arguments):
    result = subprocess.run(
        ["git", *map(str, arguments)],
        cwd=directory,
        check=True,
        capture_output=True,
        text=True,
    )
    return result.stdout.strip()


def _sha256(path):
    digest = hashlib.sha256()
    with Path(path).open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def prepare_controlify_sdl_archive(downloads, repository=SDL_REPOSITORY, revision=SDL_REVISION):
    """Fetch one exact SDL commit and create a tar archive for pinned_archive.extract()."""
    downloads = Path(downloads).resolve()
    downloads.mkdir(parents=True, exist_ok=True)
    if not re.fullmatch(r"[0-9a-f]{40}", revision):
        raise ValueError("SDL source revision must be a full 40-character commit SHA")

    short_revision = revision[:12]
    filename = f"SDL3-controlify-{short_revision}.tar"
    destination = downloads / filename

    with tempfile.TemporaryDirectory(prefix=".sdl-controlify-", dir=downloads) as temporary:
        checkout = Path(temporary) / "checkout"
        checkout.mkdir()
        _git(checkout, "init", "--quiet")
        _git(checkout, "remote", "add", "origin", repository)
        _git(checkout, "fetch", "--quiet", "--depth=1", "origin", revision)

        fetched_revision = _git(checkout, "rev-parse", "FETCH_HEAD^{commit}")
        if fetched_revision != revision:
            raise ValueError(
                f"Fetched SDL revision {fetched_revision}, expected pinned revision {revision}"
            )

        archive = Path(temporary) / filename
        _git(
            checkout,
            "archive",
            "--format=tar",
            f"--prefix=SDL3-{short_revision}/",
            f"--output={archive}",
            revision,
        )
        archive_sha256 = _sha256(archive)
        os.replace(archive, destination)

    return {
        "version": f"controlify-{short_revision}",
        "url": f"https://github.com/libsdl-org/SDL/tree/{revision}",
        "filename": filename,
        "sha256": archive_sha256,
    }



def validate_controlify_exports(readelf_output, required=CONTROLIFY_REQUIRED_SYMBOLS):
    """Require FFM entry points to be real, globally visible dynamic functions."""
    found = {}
    for line in readelf_output.splitlines():
        fields = line.split()
        if len(fields) < 8 or not fields[0].endswith(":"):
            continue
        name = fields[7].split("@", 1)[0]
        if name in required:
            found[name] = {
                "type": fields[3],
                "binding": fields[4],
                "visibility": fields[5],
                "index": fields[6],
            }

    failures = []
    for name in required:
        symbol = found.get(name)
        if symbol is None:
            failures.append(name + " (missing from dynamic symbol table)")
        elif (symbol["type"] != "FUNC" or symbol["binding"] != "GLOBAL"
              or symbol["visibility"] != "DEFAULT" or symbol["index"] == "UND"):
            failures.append(
                name + " (expected defined GLOBAL DEFAULT FUNC, found "
                + " ".join(symbol[key] for key in ("type", "binding", "visibility", "index")) + ")"
            )
    if failures:
        raise ValueError("SDL Controlify exports are not dynamically visible: " + "; ".join(failures))
    return tuple(required)


def transform_sdl_recipe(source):
    """Adapt the pinned sdl-orbis build recipe to use Controlify's exact SDL revision."""
    text = source.decode("utf-8") if isinstance(source, bytes) else str(source)

    replacements = (
        (
            "    audit['prx'] = str(orbis_prx.fself(tools, elf, arguments.paid))",
            "    controlify_symbol_table = orbis_prx.readelf(elf, '--dyn-syms')\\n"
            "    validate_controlify_exports(controlify_symbol_table)\\n"
            "    audit['prx'] = str(orbis_prx.fself(tools, elf, arguments.paid))",
        ),
        (
            "    arguments = parser.parse_args()\n",
            "    arguments = parser.parse_args()\n"
            "    controlify_upstream = prepare_controlify_sdl_archive(Path(arguments.downloads))\n",
        ),
        (
            "pinned_archive.archive(UPSTREAM, Path(arguments.downloads), arguments.fetch)",
            "pinned_archive.archive(controlify_upstream, Path(arguments.downloads), arguments.fetch)",
        ),
        (
            "summary = {'sdl3': UPSTREAM['version'], 'source_sha256': UPSTREAM['sha256'],",
            "summary = {'sdl3': controlify_upstream['version'], 'source_sha256': controlify_upstream['sha256'],",
        ),
        (
            "Path(pinned_archive.__file__), HERE / 'PORT-PROVENANCE.json',",
            "Path(pinned_archive.__file__), HERE / 'PORT-PROVENANCE.json', Path(prepare_controlify_sdl_archive.__code__.co_filename),",
        ),
        (
            ".value('cmake', cmake_version)\n             .value('arguments',",
            ".value('cmake', cmake_version)\n"
            "             .value('upstream', controlify_upstream)\n"
            "             .value('arguments',",
        ),
        (
            "required_c_exports=(required or ('SDL_Init', 'SDL_AttachVirtualJoystick')) +",
            "required_c_exports=(required or ('SDL_Init', 'SDL_AttachVirtualJoystick', "
            + ", ".join(repr(symbol) for symbol in CONTROLIFY_REQUIRED_SYMBOLS)
            + ")) +",
        ),
    )

    for original, replacement in replacements:
        if text.count(original) != 1:
            raise ValueError(
                "Pinned sdl-orbis build recipe changed; expected exactly one occurrence of "
                + repr(original)
            )
        text = text.replace(original, replacement, 1)

    return text.encode("utf-8") if isinstance(source, bytes) else text
