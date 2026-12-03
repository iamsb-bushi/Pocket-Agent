"""Pack a verified OpenCode plugin dependency tar into a deterministic APK asset."""
import argparse
import hashlib
import json
import pathlib
import tarfile
import zipfile

parser = argparse.ArgumentParser()
parser.add_argument("tar", type=pathlib.Path)
parser.add_argument("output", type=pathlib.Path)
args = parser.parse_args()
args.output.parent.mkdir(parents=True, exist_ok=True)
total = 0
count = 0
with tarfile.open(args.tar) as archive, zipfile.ZipFile(
    args.output, "w", zipfile.ZIP_DEFLATED, compresslevel=9
) as output:
    for member in sorted(archive.getmembers(), key=lambda entry: entry.name):
        path = pathlib.PurePosixPath(member.name)
        if path.is_absolute() or ".." in path.parts:
            raise ValueError(f"Unsafe archive path: {member.name}")
        if not member.isfile() or "node_modules/.bin" in member.name:
            continue
        if path.parts[0] not in {"node_modules", "package.json", "package-lock.json"}:
            raise ValueError(f"Unexpected bootstrap member: {member.name}")
        content = archive.extractfile(member).read()
        info = zipfile.ZipInfo(member.name, date_time=(2026, 10, 5, 0, 0, 0))
        info.compress_type = zipfile.ZIP_DEFLATED
        info.external_attr = 0o644 << 16
        output.writestr(info, content)
        total += len(content)
        count += 1
print(json.dumps({
    "files": count,
    "unpacked_bytes": total,
    "zip_bytes": args.output.stat().st_size,
    "sha256": hashlib.sha256(args.output.read_bytes()).hexdigest(),
}))
