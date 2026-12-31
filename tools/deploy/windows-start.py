"""Starts dittoCAD's portable exe on a model, as a person would, and stops with 1 unless it still runs, with no failure
written, 45 seconds after its window came: the check of app.yml on a machine of GitHub's, never on a person's. That
machine has no graphics card, so the 3D view is drawn by Windows' own software driver, which Direct3D alone has, and read
back into the window (--gpu-readback) as pictures are shared through Vulkan.

    python tools/deploy/windows-start.py <exe> <model.dittocad> <folder for a picture of the screen>
"""

import os
import pathlib
import subprocess
import sys
import time

FAILURES = ("dittoCAD failed", "it failed:", "a frame failed", "NoClassDefFoundError")
WINDOW = 120
STAYS = 45
SCREEN = (
    "Add-Type -AssemblyName System.Windows.Forms,System.Drawing; "
    "$b=[Windows.Forms.Screen]::PrimaryScreen.Bounds; $p=New-Object Drawing.Bitmap $b.Width,$b.Height; "
    "[Drawing.Graphics]::FromImage($p).CopyFromScreen(0,0,0,0,$p.Size); $p.Save('{}')"
)


def powershell(command):
    done = subprocess.run(["powershell", "-NoProfile", "-Command", command], capture_output=True, text=True, timeout=60)
    return done.stdout.strip()


def windows():
    """The titles of the windows dittoCAD's processes show."""
    return powershell("Get-Process dittoCAD* | Where-Object MainWindowTitle | ForEach-Object MainWindowTitle")


def written(output):
    """What the run printed and what it wrote in its logs."""
    logs = [output, *sorted((pathlib.Path.home() / ".dittocad").rglob("*.log"))]
    return {log: log.read_text("utf-8", "replace") for log in logs if log.is_file()}


def main():
    exe, model, pictures = (pathlib.Path(argument).resolve() for argument in sys.argv[1:4])
    pictures.mkdir(parents=True, exist_ok=True)
    output = pictures / "run.log"
    with output.open("wb") as out:
        subprocess.Popen(
            [str(exe), "--gpu-readback", str(model)],
            stdout=out,
            stderr=subprocess.STDOUT,
            env={**os.environ, "WGPU_BACKEND": "dx12"},
        )
        start = time.monotonic()
        title = ""
        while not title and time.monotonic() - start < WINDOW:
            time.sleep(2)
            title = windows()
        print(f"window after {time.monotonic() - start:.0f} s: {title or 'none'}")
        if title:
            time.sleep(STAYS)
        powershell(SCREEN.format(pictures / "screen.png"))
        stays = windows()
    logs = written(output)
    for log, text in logs.items():
        print(f"--- {log.name}\n{text[-6000:]}")
    failed = [line for text in logs.values() for line in text.splitlines() if any(sign in line for sign in FAILURES)]
    if not title:
        sys.exit("dittoCAD showed no window")
    if not stays:
        sys.exit("dittoCAD closed by itself")
    if failed:
        sys.exit("dittoCAD failed as it ran: " + failed[0])
    print("dittoCAD started and stayed open")


main()
