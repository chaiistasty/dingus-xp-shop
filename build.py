"""Build a server mod with JDK 25, or run the XP tests without any game files."""

import argparse
import json
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parent
MAIN = ROOT / "src/main"
TEST = ROOT / "tests/java"
BUILD = ROOT / "build"
VERSION = json.loads((MAIN / "resources/fabric.mod.json").read_text())["version"]


def java(tool, *args):
    home = os.getenv("DINGUS_JAVA_HOME") or os.getenv("JAVA_HOME")
    exe = Path(home) / "bin" / tool if home else tool
    subprocess.run([str(exe), *map(str, args)], cwd=ROOT, check=True)


def compile_to(sources, directory, cp):
    directory.mkdir()
    java(
        "javac",
        "--release",
        "25",
        "-encoding",
        "UTF-8",
        "-proc:none",
        "-d",
        directory,
        "-classpath",
        cp,
        *sorted(sources),
    )


def make_jar(classes):
    target = BUILD / f"dingus-xp-shop-{VERSION}.jar"
    files = {"LICENSE": ROOT / "LICENSE"}
    for base, pattern in ((classes, "*.class"), (MAIN / "resources", "*.json")):
        for path in base.rglob(pattern):
            files[path.relative_to(base).as_posix()] = path
    with ZipFile(target, "w") as archive:
        for name, source in sorted(files.items()):
            info = ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
            info.external_attr = 0o100644 << 16
            archive.writestr(info, source.read_bytes(), compress_type=ZIP_DEFLATED)
    print(target)


def server_classpath(server, temp):
    """Read libraries from a dedicated 26.3 server. Never start it or write into it."""
    server = server.resolve()
    game = server / "versions/26.3/server-26.3.jar"
    libs = sorted((server / "libraries").rglob("*.jar"))
    apis = list((server / "mods").glob("fabric-api-*.jar"))
    if not game.is_file() or len(apis) != 1 or not libs:
        raise SystemExit(
            "Use a prepared Fabric 26.3 server with one Fabric API jar under mods/"
        )
    jars = [game, *libs, *apis]
    with ZipFile(apis[0]) as api:
        for i, member in enumerate(api.infolist()):
            if member.filename.startswith(
                "META-INF/jars/"
            ) and member.filename.endswith(".jar"):
                path = temp / f"module-{i}.jar"
                path.write_bytes(api.read(member))
                jars.append(path)
    return os.pathsep.join(map(str, jars))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "action", choices=["test", "build", "check"], default="test", nargs="?"
    )
    parser.add_argument(
        "--classpath-file", type=Path, help="Text file with a local JDK classpath"
    )
    parser.add_argument(
        "--server",
        type=Path,
        help="Read dependencies from a dedicated Fabric 26.3 installation",
    )
    args = parser.parse_args()
    if args.server and args.classpath_file:
        parser.error("Choose either --server or --classpath-file")
    cp = (
        args.classpath_file.read_text().strip()
        if args.classpath_file
        else os.getenv("DINGUS_CLASSPATH", "")
    )
    if args.action != "test" and not cp and not args.server:
        parser.error("Use --server, DINGUS_CLASSPATH or --classpath-file (see README)")
    BUILD.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=BUILD) as tmp:
        base = Path(tmp)
        classes = base / "classes"
        if args.action == "test":
            compile_to(
                [
                    MAIN / "java/dev/dingus/shop/XpMath.java",
                    TEST / "dev/dingus/shop/XpMathTest.java",
                ],
                classes,
                base,
            )
        else:
            if args.server:
                cp = server_classpath(args.server, base)
            compile_to((MAIN / "java").rglob("*.java"), classes, cp)
            if args.action == "check":
                compile_to(
                    TEST.rglob("*.java"), base / "tests", str(classes) + os.pathsep + cp
                )
            make_jar(classes)
        if args.action != "build":
            java(
                "java",
                "-ea",
                "-cp",
                os.pathsep.join(map(str, [classes, base / "tests"])),
                "dev.dingus.shop.XpMathTest",
            )


if __name__ == "__main__":
    main()
