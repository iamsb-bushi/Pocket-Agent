"""Reproduce pinned Android library-name/loader adaptations, not model auth.

Inputs must be the exact upstream binaries in NATIVE_RUNTIME.md. Only ELF
DT_NEEDED strings and musl's unusable localhost DNS default are changed.
"""
import argparse
import hashlib
import json
import pathlib
import struct

PINS = {
    "opencode": ("0fc925d7f8f9562c90cd9d684ac96baadedb360e75602f074942a484bcecfa75",
                 "9a2fad1521ac5b0f3269cc13a63905f14449144609d4ce8e7dc739b061cafb6c"),
    "loader": ("b5afeb0dcc9e22e92f1088566b0d1c1562ef567a4abebaf4b0fd14000800b8ed",
               "3ecc23031aef311e47ea83fa9ef2c57c01d208f50b232617322d870dd47f4318"),
    "gcc": ("2d945d6ce360769b41fbffc652c2440014bbd69416f13fe206fbac19d32c9431",
            "72e28f2b3088c2a80f7c53a4ee612296bcc39bf1900f62bb5ef10b52de63794a"),
    "stdcpp": ("85f2cd6db79578ab58be4d12b7df7482ebc003a37496c7544956d9157f8a2b3f",
               "6d700a766cfe26f5ffe31f2ee2b5b0b8387d309c4381110fea8aaa4bed2b9997"),
}
# Explicitly selected V2 engine. Its dependency payloads are the unchanged V1 pins.
ENGINE_PINS = {
    "2.2.6": ("6c89b7a12b10812703215910df45bba5304998f744c96b6a9f19ddee0946d9ef",
              "6b6ba0efc603146a9f735d03f0715584a28d3185209deb241bd0827f41a83d36"),
}
ENGINE_NEEDED = {
    "2.2.6": ({b"libstdc++.so.6", b"libc.musl-aarch64.so.1"},
              {b"libstdcpp.so", b"libmusl.so"}),
}
RENAMES = {b"libgcc_s.so.1": b"libgcc.so", b"libstdc++.so.6": b"libstdcpp.so",
           b"libc.musl-aarch64.so.1": b"libmusl.so"}


def digest(value):
    return hashlib.sha256(value).hexdigest()


def needed_names(data):
    if data[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<H", data, 18)[0] != 183:
        raise ValueError("Expected a little-endian AArch64 ELF64 file")
    phoff = struct.unpack_from("<Q", data, 32)[0]
    size, count = struct.unpack_from("<HH", data, 54)
    headers = [struct.unpack_from("<IIQQQQQQ", data, phoff + i * size) for i in range(count)]
    dynamic = next(item for item in headers if item[0] == 2)
    entries = [struct.unpack_from("<QQ", data, offset)
               for offset in range(dynamic[2], dynamic[2] + dynamic[5], 16)]
    strings_va = next(value for tag, value in entries if tag == 5)
    load = next(item for item in headers
                if item[0] == 1 and item[3] <= strings_va < item[3] + item[5])
    base = load[2] + strings_va - load[3]
    for tag, index in entries:
        if tag == 1:
            start = base + index
            end = data.index(0, start)
            yield start, end, bytes(data[start:end])


def adapt(kind, source, pin=None, expected=None):
    data = bytearray(source.read_bytes())
    pin = pin or PINS[kind]
    if digest(data) != pin[0]:
        raise ValueError(f"Unrecognized upstream {kind}: {source}")
    if kind == "loader":
        old = b"127.0.0.1\0"
        if data.count(old) != 1:
            raise ValueError("Unexpected musl DNS fallback layout")
        data = data.replace(old, b"1.1.1.1\0".ljust(len(old), b"\0"))
    else:
        needed = list(needed_names(data))
        if expected and {name for _, _, name in needed} != expected[0]:
            raise ValueError(f"Unexpected upstream {kind} dependencies")
        for start, end, name in needed:
            if name in RENAMES:
                replacement = RENAMES[name]
                if len(replacement) > end - start:
                    raise ValueError("Replacement would change the ELF layout")
                data[start:end] = replacement.ljust(end - start, b"\0")
        if expected and {name for _, _, name in needed_names(data)} != expected[1]:
            raise ValueError(f"Unexpected adapted {kind} dependencies")
    if digest(data) != pin[1]:
        raise ValueError(f"Unexpected adapted {kind} hash")
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--engine-version", choices=tuple(ENGINE_PINS))
    parser.add_argument("--engine-only", action="store_true",
                        help="Build only the pinned engine into a new, empty output directory")
    for name in PINS:
        parser.add_argument("--" + name, type=pathlib.Path)
    parser.add_argument("--output", required=True, type=pathlib.Path)
    args = parser.parse_args()
    if args.engine_only and not args.engine_version:
        parser.error("--engine-only requires an explicitly pinned --engine-version")
    kinds = ["opencode"] if args.engine_only else list(PINS)
    for kind in kinds:
        if getattr(args, kind) is None:
            parser.error(f"--{kind} is required")
    if args.engine_only and any(getattr(args, kind) is not None for kind in ("loader", "gcc", "stdcpp")):
        parser.error("--engine-only cannot change other libraries")
    targets = {"opencode": ["libopencode.so"], "loader": ["libopencode_loader.so", "libmusl.so"],
               "gcc": ["libgcc.so"], "stdcpp": ["libstdcpp.so"]}
    source_paths = {getattr(args, kind).resolve() for kind in kinds}
    for names in (targets[kind] for kind in kinds):
        for name in names:
            if (args.output / name).resolve() in source_paths:
                raise ValueError("Output must not overwrite an upstream input")
    if args.engine_version and args.output.exists() and any(args.output.iterdir()):
        raise ValueError("A new-version output must be a new, empty directory")
    values = {kind: adapt(kind, getattr(args, kind),
                          ENGINE_PINS[args.engine_version] if kind == "opencode" and args.engine_version else None,
                          ENGINE_NEEDED[args.engine_version] if kind == "opencode" and args.engine_version else None)
              for kind in kinds}
    args.output.mkdir(parents=True, exist_ok=True)
    report = {}
    for kind, value in values.items():
        for name in targets[kind]:
            (args.output / name).write_bytes(value)
            report[name] = {"bytes": len(value), "sha256": digest(value)}
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
