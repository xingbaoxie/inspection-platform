#!/usr/bin/env bash
# Package the Ubuntu 26.04 x86_64 gauge environment offline. Run as the app owner.
# Only Python, its shared libraries and the installed packages enter the image.
set -euo pipefail
base=${1:?supply gauge_api directory}
python=/usr/bin/python3.14
lib=/usr/lib/x86_64-linux-gnu
packages=$base/.venv/lib/python3.14/site-packages
test -d "$packages/torch"
test -d "$packages/cv2"
tmp=$(mktemp -d .vision-root.XXXXXXXX)
trap 'rm -r -- "$tmp"' EXIT
root=$tmp/root
mkdir -p "$root"/{usr/bin,usr/lib,usr/lib64,bin,sbin,etc,tmp,data,opt/packages}
chmod 1777 "$root/tmp"
cp -L "$python" "$root/usr/bin/"
ln -s python3.14 "$root/usr/bin/python3"
cp -L /bin/sh "$root/bin/"
cp -L /sbin/ldconfig "$root/sbin/"
cp -a /usr/lib/python3.14 "$root/usr/lib/"
ln -s usr/lib "$root/lib"
ln -s usr/lib64 "$root/lib64"
cp -L /lib64/ld-linux-x86-64.so.2 "$root/usr/lib64/"
printf 'vision:x:10003:10003:vision:/tmp:/bin/sh\n' > "$root/etc/passwd"
printf 'vision:x:10003:\n' > "$root/etc/group"
printf 'hosts: files dns\n' > "$root/etc/nsswitch.conf"
# Include native dependencies of Python extensions, OpenCV and PyTorch.
# Driver libraries are provided by the NVIDIA container runtime.
libs=("$lib"/{libGL.so.1,libglib-2.0.so.0,libgthread-2.0.so.0,libstdc++.so.6,libfribidi.so.0,libgomp.so.1,libnuma.so.1,libatomic.so.1,libpthread.so.0,librt.so.1,libdl.so.2,libutil.so.1})
{
  printf '%s\n' "${libs[@]}"
  ldd "$python" /bin/sh /usr/lib/python3.14/lib-dynload/*.so "${libs[@]}" | awk '$2=="=>" && $3~/^\// {print $3}'
} | sort -u > "$tmp/libs"
mkdir -p "$root$lib"
while read -r path; do cp -L "$path" "$root$lib/"; done < "$tmp/libs"
tar --owner=0 --group=0 --exclude='__pycache__' --exclude='sitecustomize.py' \
    -cf - -C "$root" . --transform='s,^site-packages,opt/packages,' \
    -C "$(dirname "$packages")" site-packages
