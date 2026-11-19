using System;
using System.Diagnostics;
using System.IO;
using System.Windows.Forms;

// The installed dittoCAD.exe: starts the app image named in current.txt beside it, in images\<name>\dittoCAD.exe, passing
// every argument on. Each build gets a folder of its own, so a running dittoCAD keeps its files while the next is installed.
static class Start {
    [STAThread]
    static int Main(string[] args) {
        string dir = AppDomain.CurrentDomain.BaseDirectory;
        try {
            string current = File.ReadAllText(Path.Combine(dir, "current.txt")).Trim();
            string exe = Path.Combine(dir, "images", current, "dittoCAD.exe");
            var start = new ProcessStartInfo(exe) { UseShellExecute = false, WorkingDirectory = Path.GetDirectoryName(exe) };
            start.Arguments = string.Join(" ", Array.ConvertAll(args, a => "\"" + a.Replace("\"", "\\\"") + "\""));
            // The app ties its files to this exe, which stays where it is, never to the image, which each build replaces.
            start.EnvironmentVariables["DITTOCAD_EXE"] = Process.GetCurrentProcess().MainModule.FileName;
            Process.Start(start);
            return 0;
        } catch (Exception e) {
            MessageBox.Show("dittoCAD could not start: " + e.Message, "dittoCAD");
            return 1;
        }
    }
}
