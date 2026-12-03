"""Pinned Alpine ARM64 userland; does not download or execute Termux packages.
See LINUX_RUNTIME.md for provenance and build reproduction.
"""
import argparse, hashlib, importlib.util, json, pathlib

PINS = {
    # APK r20 enables unconditional setgid/setuid in applet dispatch. Zygote's
    # app seccomp rejects those syscalls even when the IDs would not change.
    # This is the corresponding-source rebuild with SUID and utmp disabled.
    "busybox-android/busybox-android": ("75bf26f5b6360595539294c4cf6365512d21ceb97f3f8cc9652a1c9460d79ded", "libbusybox.so"),
    "ripgrep": ("a28c48d4c208658b44cd5573b9a8f9792cebd055a862ae14482c5327314d1af1", "libripgrep.so"),
    "pcre2": ("96f12ce474c569cb775e322d40b3ff63c6879a35eed7b65e49c3b864ddfaccd0", "libpcre2.so"),
}
spec = importlib.util.spec_from_file_location("native", pathlib.Path(__file__).with_name("pack-native-runtime.py"))
native = importlib.util.module_from_spec(spec)
spec.loader.exec_module(native)

def main():
    p = argparse.ArgumentParser()
    p.add_argument("--inputs", type=pathlib.Path, required=True)
    p.add_argument("--output", type=pathlib.Path, required=True)
    a = p.parse_args(); a.output.mkdir(parents=True, exist_ok=True)
    result = {}
    for name, (expected, output) in PINS.items():
        data = bytearray((a.inputs / (name + ".elf")).read_bytes())
        if hashlib.sha256(data).hexdigest() != expected: raise ValueError("Unrecognized input: " + name)
        renames = {**native.RENAMES, b"libpcre2-8.so.0": b"libpcre2.so"}
        for start, end, original in list(native.needed_names(data)):
            if original not in renames: raise ValueError("Unbundled dependency: " + repr(original))
            data[start:end] = renames[original].ljust(end - start, b"\0")
        (a.output / output).write_bytes(data)
        result[output] = {"source_sha256": expected, "sha256": hashlib.sha256(data).hexdigest(), "bytes": len(data)}
    print(json.dumps(result, indent=2))

if __name__ == "__main__": main()
