#!/usr/bin/env python3
"""Check Android string resources and report possible unused names without building an APK."""
import re
import sys
from pathlib import Path
from xml.etree import ElementTree

MAIN = Path(__file__).resolve().parents[1] / "app/src/main"
# Keep this list explicit so deleting an entire locale also fails the check.
LOCALES = ("de", "es", "fr", "it", "ja", "ko", "pt-rBR", "zh-rCN", "zh-rTW")
CODE = re.compile(r"(?<![\w.])(?:me\.zerot2\.talaria\.)?R\.(string|plurals)\.(\w+)")
XML = re.compile(r"(?<!\\)@(string|plurals)/([\w.]+)")


def resources(folder):
    """Resource name to translatability across all XML files of one configuration."""
    if not folder.is_dir():
        raise ValueError(f"Missing directory {folder.name}")
    found = {}
    for path in sorted(folder.glob("*.xml")):
        if path.name.startswith("."):
            continue
        for entry in ElementTree.parse(path).getroot():
            if entry.tag not in ("string", "plurals"):
                continue
            key = f"{entry.tag}/{entry.attrib['name']}"
            if key in found:
                raise ValueError(f"Duplicate {key} in {folder.name}")
            if entry.tag == "plurals" and entry.find("item[@quantity='other']") is None:
                raise ValueError(f"Missing other quantity for {key} in {folder.name}")
            values = entry.findall("item") if entry.tag == "plurals" else [entry]
            if any(not "".join(value.itertext()).strip() for value in values):
                raise ValueError(f"Empty {key} in {folder.name}")
            found[key] = entry.get("translatable") != "false"
    return found


def references(main):
    """Look for direct uses in production code, XML and the manifest. Ignore android.R."""
    used = set()
    for path in main.rglob("*"):
        if path.name.startswith(".") or path.suffix not in {".kt", ".java", ".xml"}:
            continue
        pattern = XML if path.suffix == ".xml" else CODE
        for kind, name in pattern.findall(path.read_text(encoding="utf-8")):
            used.add(f"{kind}/{name}")
    return used


def check(main=MAIN, locales=LOCALES):
    base = resources(main / "res/values")
    required = {name for name, translate in base.items() if translate}
    if not required:
        raise ValueError("No default translatable strings or plurals found")
    errors = []
    for locale in locales:
        folder = main / "res" / f"values-{locale}"
        translated = resources(folder)
        errors.extend(f"{folder.name} missing {key}" for key in sorted(required - translated.keys()))
        errors.extend(f"{folder.name} has no default for {key}" for key in sorted(translated.keys() - base.keys()))
    used = references(main)
    errors.extend(f"Missing default for referenced {key}" for key in sorted(used - base.keys()))
    unused = base.keys() - used
    print(f"Checked {len(base)} resources, {len(required)} translatable, {len(locales)} locales, "
          f"{len(errors)} errors, {len(unused)} possibly unused")
    for error in errors:
        print(error, file=sys.stderr)
    # A name can also be resolved at runtime. Never make this hint a build failure.
    for key in sorted(unused):
        print(f"Possibly unused {key}")
    return int(bool(errors))


if __name__ == "__main__":
    try:
        sys.exit(check())
    except (ElementTree.ParseError, ValueError, OSError) as error:
        sys.exit(str(error))
