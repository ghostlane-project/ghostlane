#!/usr/bin/env python3
"""The version record and the icon of the Windows programs we build.

Windows shows a program's version record in Task Manager, in the question before
administrator rights and in the file's Properties. jpackage leaves the one of its
Java next to ours, and the programs beside the app have none at all. This makes
the bytes and reads them back; scripts/windows-version.ps1 has Windows write
them, and scripts/windows-installer/check.ps1 asks `check` of the finished files.

  windows-version.py plan --file PROGRAM --description TEXT --version 1.0.N
                          [--copyright TEXT] [--icon FILE.ico] --out DIR
      writes into DIR the blocks and plan.tsv: type, name, language and file of
      each resource to write. Every language the program already has a version
      record in gets ours, so none of another maker is left.
  windows-version.py check --file PROGRAM --description TEXT [--icon]
      exits 1 and says why unless every version record of PROGRAM is ours.

Python 3.9+, standard library only; reads a program without Windows.
"""
import argparse
import os
import struct
import sys

PRODUCT = "Ghostlane"
ICON, VERSION, GROUP_ICON = 3, 16, 14
ENGLISH = 0x0409
FOREIGN = ("openjdk", "eclipse", "adoptium")


def resources(path):
    """(type, name, language, bytes) of every resource of a Windows program."""
    with open(path, "rb") as f:
        data = f.read()
    if data[:2] != b"MZ":
        raise ValueError(f"{path} is no Windows program")
    pe = struct.unpack_from("<I", data, 60)[0]
    sections = struct.unpack_from("<H", data, pe + 6)[0]
    optional = pe + 24
    size = struct.unpack_from("<H", data, pe + 20)[0]
    directories = optional + (112 if struct.unpack_from("<H", data, optional)[0] == 0x20B else 96)
    start = struct.unpack_from("<I", data, directories + 2 * 8)[0]
    table = [struct.unpack_from("<8sIIII", data, optional + size + 40 * i) for i in range(sections)]

    def offset(address):
        for _, virtual_size, virtual, raw_size, raw in table:
            if virtual <= address < virtual + max(virtual_size, raw_size):
                return raw + address - virtual
        raise ValueError(f"{path} points outside its sections")

    found = []
    if not start:
        return found
    base = offset(start)

    def walk(at, above):
        named, numbered = struct.unpack_from("<HH", data, at + 12)
        for i in range(named + numbered):
            name, child = struct.unpack_from("<II", data, at + 16 + 8 * i)
            if name & 0x80000000:
                text = base + (name & 0x7FFFFFFF)
                length = struct.unpack_from("<H", data, text)[0]
                name = data[text + 2:text + 2 + 2 * length].decode("utf-16le")
            if child & 0x80000000:
                walk(base + (child & 0x7FFFFFFF), above + (name,))
            else:
                address, length = struct.unpack_from("<II", data, base + child)
                body = offset(address)
                found.append(above + (name, data[body:body + length]))

    walk(base, ())
    return found


def _wide(text):
    return (text + "\0").encode("utf-16le")


def _pad(blob):
    return blob + bytes((4 - len(blob) % 4) % 4)


def _block(key, value=b"", value_length=None, text=False, children=()):
    """One block of a version record: a header, its key, its value and the blocks in it."""
    body = _pad(bytes(6) + _wide(key)) + value
    for child in children:
        body = _pad(body) + child
    length = len(value) if value_length is None else value_length
    return struct.pack("<HHH", len(body), length, 1 if text else 0) + body[6:]


def version_info(description, version, file_name, copyright_text=None, company=PRODUCT, product=PRODUCT):
    """A whole VS_VERSIONINFO resource, in English."""
    numbers = [int(part) for part in version.split(".")]
    numbers = (numbers + [0, 0, 0, 0])[:4]
    high, low = numbers[0] << 16 | numbers[1], numbers[2] << 16 | numbers[3]
    fixed = struct.pack("<13I", 0xFEEF04BD, 0x00010000, high, low, high, low, 0, 0, 0x00040004, 1, 0, 0, 0)
    strings = [("CompanyName", company), ("FileDescription", description), ("FileVersion", version),
               ("InternalName", file_name), ("LegalCopyright", copyright_text), ("OriginalFilename", file_name),
               ("ProductName", product), ("ProductVersion", version)]
    entries = [_block(key, _wide(value), len(value) + 1, True) for key, value in strings if value]
    return _block("VS_VERSION_INFO", fixed, children=(
        _block("StringFileInfo", text=True, children=(_block("040904B0", text=True, children=entries),)),
        _block("VarFileInfo", text=True, children=(
            _block("Translation", struct.pack("<HH", ENGLISH, 1200), children=()),)),
    ))


def strings_of(block):
    """The texts of a version record, by their keys."""
    found = {}

    def walk(at):
        length, value_length, is_text = struct.unpack_from("<HHH", block, at)
        end = at + 6
        while block[end:end + 2] != b"\0\0":
            end += 2
        key = block[at + 6:end].decode("utf-16le")
        inside = at + (end + 2 - at + 3) // 4 * 4
        if is_text and value_length:
            found[key] = block[inside:inside + 2 * value_length].decode("utf-16le").rstrip("\0")
        elif key in ("VS_VERSION_INFO", "StringFileInfo", "VarFileInfo") or (len(key) == 8 and is_text):
            child = inside + (value_length + 3) // 4 * 4 if key == "VS_VERSION_INFO" else inside
            while child < at + length:
                size = struct.unpack_from("<H", block, child)[0]
                if not size:
                    break
                walk(child)
                child += (size + 3) // 4 * 4

    walk(0)
    return found


def icon_resources(path):
    """The group record and the pictures of an .ico file, as a program carries them."""
    with open(path, "rb") as f:
        data = f.read()
    reserved, kind, count = struct.unpack_from("<HHH", data, 0)
    if reserved or kind != 1 or not count:
        raise ValueError(f"{path} is no icon")
    group, pictures = struct.pack("<HHH", 0, 1, count), []
    for number in range(1, count + 1):
        width, height, colours, zero, planes, bits, size, at = struct.unpack_from("<BBBBHHII", data, 6 + 16 * (number - 1))
        group += struct.pack("<BBBBHHIH", width, height, colours, zero, planes, bits, size, number)
        pictures.append(data[at:at + size])
    return group, pictures


def plan(args):
    name = os.path.basename(args.file)
    block = version_info(args.description, args.version, name, args.copyright)
    wanted = sorted({(n, lang) for t, n, lang, _ in resources(args.file) if t == VERSION}, key=repr) or [(1, ENGLISH)]
    entries = [(VERSION, n, lang, block) for n, lang in wanted]
    if args.icon:
        # A program that has an icon keeps it.
        if any(t == GROUP_ICON for t, *_ in resources(args.file)):
            print(f"{name} has an icon of its own")
        else:
            group, pictures = icon_resources(args.icon)
            entries += [(ICON, number, ENGLISH, picture) for number, picture in enumerate(pictures, 1)]
            entries.append((GROUP_ICON, 1, ENGLISH, group))
    os.makedirs(args.out, exist_ok=True)
    lines = []
    for number, (kind, resource, lang, body) in enumerate(entries):
        if not isinstance(resource, int):
            raise ValueError(f"{name} names a resource '{resource}', which this does not write")
        file = os.path.join(os.path.abspath(args.out), f"{number}.bin")
        with open(file, "wb") as f:
            f.write(body)
        lines.append(f"{kind}\t{resource}\t{lang}\t{file}")
    with open(os.path.join(args.out, "plan.tsv"), "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")


def problems(path, description, icon=False):
    """What is not ours in the version records of a program; empty when all of it is."""
    name = os.path.basename(path)
    all_of_it = resources(path)
    records = [(lang, body) for t, _, lang, body in all_of_it if t == VERSION]
    if not records:
        return [f"{name} has no version record"]
    found = []
    for lang, body in records:
        texts = strings_of(body)
        for key, wanted in (("FileDescription", description), ("ProductName", PRODUCT), ("CompanyName", PRODUCT)):
            if texts.get(key) != wanted:
                found.append(f"{name}, language {lang}: {key} is '{texts.get(key)}', not '{wanted}'")
        said = " ".join(texts.values()).lower()
        found += [f"{name}, language {lang}: names {word}" for word in FOREIGN if word in said]
    if icon and not any(t == GROUP_ICON for t, *_ in all_of_it):
        found.append(f"{name} has no icon")
    return found


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    commands = parser.add_subparsers(dest="command", required=True)
    one = commands.add_parser("plan")
    one.add_argument("--file", required=True)
    one.add_argument("--description", required=True)
    one.add_argument("--version", required=True)
    one.add_argument("--copyright")
    one.add_argument("--icon")
    one.add_argument("--out", required=True)
    two = commands.add_parser("check")
    two.add_argument("--file", required=True)
    two.add_argument("--description", required=True)
    two.add_argument("--icon", action="store_true")
    args = parser.parse_args(argv)
    if args.command == "plan":
        plan(args)
        return 0
    found = problems(args.file, args.description, args.icon)
    for line in found:
        print(line)
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
