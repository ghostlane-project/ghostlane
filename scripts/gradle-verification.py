#!/usr/bin/env python3
"""gradle/verification-metadata.xml: the parts of several systems made one file.

  gradle-verification.py merge <out> <part>...   every file of every part, once
  gradle-verification.py diff <old> <new>        what a change of dependencies brings
  gradle-verification.py count <file>

One file with two different sums is two different files under one name: `merge`
stops there. A sum that differs from the one in the repository for the same
version is what this file exists to catch: `diff` says it first.
"""
import sys
import xml.etree.ElementTree as ET

NS = "https://schema.gradle.org/dependency-verification"
HEAD = """<?xml version="1.0" encoding="UTF-8"?>
<verification-metadata xmlns="https://schema.gradle.org/dependency-verification" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="https://schema.gradle.org/dependency-verification https://schema.gradle.org/dependency-verification/dependency-verification-1.3.xsd">
   <configuration>
      <verify-metadata>true</verify-metadata>
      <verify-signatures>false</verify-signatures>
      <trusted-artifacts>
         <trust file=".*-(sources|javadoc)[.]jar" regex="true" reason="read by an editor, never built or run"/>
      </trusted-artifacts>
   </configuration>
   <components>
"""


def read(path):
    """(group, name, version) -> file name -> sum"""
    out = {}
    for component in ET.parse(path).getroot().iter("{%s}component" % NS):
        key = (component.get("group"), component.get("name"), component.get("version"))
        for artifact in component.iter("{%s}artifact" % NS):
            sums = [s.get("value") for s in artifact.iter("{%s}sha256" % NS)]
            also = [s.get("value") for s in artifact.iter("{%s}also-trust" % NS)]
            if len(sums) != 1 or also or len(sums[0]) != 64:
                sys.exit("%s: %s of %s has no single SHA-256" % (path, artifact.get("name"), ":".join(key)))
            out.setdefault(key, {})[artifact.get("name")] = sums[0]
    return out


def attribute(text):
    return text.replace("&", "&amp;").replace("<", "&lt;").replace('"', "&quot;")


def merge(out, parts):
    whole = {}
    for part in parts:
        found = read(part)
        print("%s: %d modules, %d files" % (part, len(found), sum(map(len, found.values()))))
        for key, files in found.items():
            have = whole.setdefault(key, {})
            for name, value in files.items():
                if have.setdefault(name, value) != value:
                    sys.exit("%s of %s has two sums: %s and %s" % (name, ":".join(key), have[name], value))
    with open(out, "w", encoding="utf-8", newline="\n") as f:
        f.write(HEAD)
        for key in sorted(whole):
            f.write('      <component group="%s" name="%s" version="%s">\n' % tuple(map(attribute, key)))
            for name in sorted(whole[key]):
                f.write('         <artifact name="%s">\n            <sha256 value="%s"/>\n         </artifact>\n' % (attribute(name), whole[key][name]))
            f.write("      </component>\n")
        f.write("   </components>\n</verification-metadata>\n")
    count(out)


def count(path):
    found = read(path)
    print("%s: %d modules, %d files" % (path, len(found), sum(map(len, found.values()))))


def diff(old, new):
    was, now = read(old), read(new)
    changed = [(k, n) for k in was for n in was[k] if now.get(k, {}).get(n, was[k][n]) != was[k][n]]
    for key, name in changed:
        print("- **another sum for the same version**: %s, %s" % (":".join(key), name))
    for key in sorted(set(now) - set(was)):
        print("- new: %s" % ":".join(key))
    for key in sorted(set(was) - set(now)):
        print("- gone: %s" % ":".join(key))
    if changed:
        sys.exit(1)


if __name__ == "__main__":
    args = sys.argv[1:]
    if len(args) >= 3 and args[0] == "merge":
        merge(args[1], args[2:])
    elif len(args) == 3 and args[0] == "diff":
        diff(args[1], args[2])
    elif len(args) == 2 and args[0] == "count":
        count(args[1])
    else:
        sys.exit(__doc__)
