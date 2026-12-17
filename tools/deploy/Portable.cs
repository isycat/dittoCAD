using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Windows.Forms;

// dittoCAD as one portable exe. The app (jar, Java runtime, native libraries, AOT cache) is a zip appended to this exe,
// with a trailer naming the build. Java cannot run from inside a file, so the first start of a build unpacks it once to
// "dittoCAD builds\<build>" beside this exe (DITTOCAD_CACHE overrides the folder), never into a hidden system folder;
// later starts go straight to it, and every other build goes once nothing runs from it. The JVM
// then runs inside this process through the runtime's jli.dll, as jpackage's own launcher does, so the window belongs
// to this exe and a taskbar pin of it groups the running app. Without a bundled runtime (the no-JRE exe), Java 25 or
// newer is found through JAVA_HOME or PATH.
//   dittoCAD.exe [args]             starts the app, passing the args on
//   dittoCAD.exe --dittocad-unpack  only unpacks this build, then exits
static class Portable {
    const string Magic = "DCADPK01";
    const int IdBytes = 64;
    const int TrailerBytes = IdBytes + 8 + 8;
    // Every unpacked file gets this time: the AOT cache checks its jar's and runtime's times and sizes, and the build
    // set the same time on them before training it.
    static readonly DateTime FixedTime = new DateTime(2020, 1, 1, 0, 0, 0, DateTimeKind.Utc);

    [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
    delegate int JliLaunch(int argc, IntPtr argv, int jargc, IntPtr jargv, int appclassc, IntPtr appclassv,
        string fullversion, string dotversion, string pname, string lname,
        byte javaargs, byte cpwildcard, byte javaw, int ergo);

    [DllImport("kernel32", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern IntPtr LoadLibraryEx(string path, IntPtr file, uint flags);

    [DllImport("kernel32", CharSet = CharSet.Ansi, SetLastError = true)]
    static extern IntPtr GetProcAddress(IntPtr module, string name);

    [STAThread]
    static int Main(string[] args) {
        bool unpackOnly = args.Length == 1 && args[0] == "--dittocad-unpack";
        try {
            string exe = Process.GetCurrentProcess().MainModule.FileName;
            string id;
            long zipStart, zipLength;
            ReadTrailer(exe, out id, out zipStart, out zipLength);
            string cache = Environment.GetEnvironmentVariable("DITTOCAD_CACHE");
            if (string.IsNullOrEmpty(cache)) {
                cache = Path.Combine(Path.GetDirectoryName(exe), "dittoCAD builds");
            }
            string home = Path.Combine(cache, id);
            if (!Directory.Exists(home)) Unpack(exe, zipStart, zipLength, cache, home);
            Directory.SetLastWriteTimeUtc(home, DateTime.UtcNow);
            ForgetOldBuilds(cache, id);
            if (unpackOnly) return 0;
            return Launch(exe, home, args);
        } catch (Exception e) {
            // Unpacking is asked for by a script that reads the exit code: a dialog would only hold it up.
            if (unpackOnly) Console.Error.WriteLine("dittoCAD could not unpack: " + e.Message);
            else MessageBox.Show("dittoCAD could not start: " + e.Message, "dittoCAD", MessageBoxButtons.OK, MessageBoxIcon.Error);
            return 1;
        }
    }

    static void ReadTrailer(string exe, out string id, out long zipStart, out long zipLength) {
        using (var f = new FileStream(exe, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete)) {
            if (f.Length < TrailerBytes) throw new InvalidDataException("this exe carries no app");
            var t = new byte[TrailerBytes];
            f.Seek(-TrailerBytes, SeekOrigin.End);
            ReadFully(f, t);
            if (Encoding.ASCII.GetString(t, IdBytes + 8, 8) != Magic) throw new InvalidDataException("this exe carries no app");
            id = Encoding.UTF8.GetString(t, 0, IdBytes).TrimEnd('\0');
            zipLength = BitConverter.ToInt64(t, IdBytes);
            zipStart = f.Length - TrailerBytes - zipLength;
            if (id.Length == 0 || zipStart < 0 || id.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0) throw new InvalidDataException("the app in this exe is damaged");
        }
    }

    // Unpacked beside its final name, then renamed, so a start that is stopped halfway leaves no half build behind, and
    // two starts at once both end on the one that finished first.
    static void Unpack(string exe, long zipStart, long zipLength, string cache, string home) {
        Directory.CreateDirectory(cache);
        string partial = home + ".partial-" + Process.GetCurrentProcess().Id;
        if (Directory.Exists(partial)) Directory.Delete(partial, true);
        using (var f = new FileStream(exe, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete))
        using (var zip = new ZipArchive(new Window(f, zipStart, zipLength), ZipArchiveMode.Read)) {
            string root = Path.GetFullPath(partial) + Path.DirectorySeparatorChar;
            foreach (var entry in zip.Entries) {
                string target = Path.GetFullPath(Path.Combine(partial, entry.FullName));
                if (!target.StartsWith(root, StringComparison.OrdinalIgnoreCase)) throw new InvalidDataException("the app in this exe is damaged");
                if (entry.FullName.EndsWith("/")) { Directory.CreateDirectory(target); continue; }
                Directory.CreateDirectory(Path.GetDirectoryName(target));
                entry.ExtractToFile(target);
                File.SetLastWriteTimeUtc(target, FixedTime);
            }
        }
        ShareJavaClasses(partial);
        MoveIntoPlace(partial, home);
    }

    // Windows refuses to rename a folder while anything holds a file in it open, as a scanner may just after the files
    // are written, so the rename is tried again, the waits doubling, about 13 s in all.
    static void MoveIntoPlace(string partial, string home) {
        for (int wait = 100; !Directory.Exists(home); wait *= 2) {
            try {
                Directory.Move(partial, home);
                return;
            } catch (IOException) {
                if (wait > 6400 && !Directory.Exists(home)) throw;
            } catch (UnauthorizedAccessException) {
                if (wait > 6400 && !Directory.Exists(home)) throw;
            }
            Thread.Sleep(wait);
        }
        Directory.Delete(partial, true);
    }

    // The archive of the runtime's own classes that every start maps rather than loads, as jlink's
    // --generate-cds-archive writes it; a runtime made for Windows on another platform (tools/deploy/cloud-exe.sh)
    // comes without, since only a Windows JVM can write it. Once per build, as it is unpacked.
    static void ShareJavaClasses(string build) {
        string java = Path.Combine(build, "runtime", "bin", "java.exe");
        string server = Path.Combine(build, "runtime", "bin", "server");
        if (!File.Exists(java) || File.Exists(Path.Combine(server, "classes.jsa"))) return;
        foreach (var options in new[] { "-Xshare:dump", "-XX:-UseCompressedOops -XX:SharedArchiveFile=\"" + Path.Combine(server, "classes_nocoops.jsa") + "\" -Xshare:dump" }) {
            var start = new ProcessStartInfo(java, options) { UseShellExecute = false, CreateNoWindow = true };
            using (var dump = Process.Start(start)) {
                dump.WaitForExit();
                if (dump.ExitCode != 0) throw new IOException("the Java runtime could not archive its classes (java " + options + ", exit " + dump.ExitCode + ")");
            }
        }
    }

    // Only this build stays; every other goes once nothing runs from it (a folder in use cannot be renamed, so a build
    // still running stays until a later start).
    static void ForgetOldBuilds(string cache, string id) {
        try {
            var builds = new DirectoryInfo(cache).GetDirectories()
                .Where(d => d.Name != id && !d.Name.Contains(".partial-") && !d.Name.StartsWith("gone-"))
                .ToList();
            foreach (var d in builds) {
                string gone = Path.Combine(cache, "gone-" + d.Name);
                try { d.MoveTo(gone); Directory.Delete(gone, true); } catch (Exception) { }
            }
        } catch (Exception) { }
    }

    static int Launch(string exe, string home, string[] args) {
        // dittoCAD.launch: one JVM option per line, then "main=<class>"; "java=<version>" when no runtime is bundled.
        var options = new List<string>();
        string main = null;
        int needJava = 0;
        foreach (var raw in File.ReadAllLines(Path.Combine(home, "dittoCAD.launch"))) {
            string line = raw.Trim();
            if (line.Length == 0) continue;
            if (line.StartsWith("main=")) main = line.Substring(5);
            else if (line.StartsWith("java=")) needJava = int.Parse(line.Substring(5));
            else options.Add(line.Replace("$HOME", home));
        }
        string javaHome = needJava == 0 ? Path.Combine(home, "runtime") : FindJava(needJava);
        string bin = Path.Combine(javaHome, "bin");
        string system = Environment.GetFolderPath(Environment.SpecialFolder.System);
        string windows = Environment.GetFolderPath(Environment.SpecialFolder.Windows);
        var argv = new List<string> { Path.Combine(bin, "java.exe") };
        argv.Add("-Djava.library.path=" + string.Join(";", new[] { bin, Path.Combine(home, "native"), system, windows, Environment.GetEnvironmentVariable("PATH") ?? "" }));
        argv.Add("-Ddittocad.exe=" + exe);
        // The exe names itself as the toolkit's launchers do (toolkit.shell.Launcher): the launcher, and the single file
        // whose own process the Java runs in. What starts the app again starts this exe with the app's arguments alone,
        // as a window check does on a private desktop (toolkit.ui.host.PrivateDesktop); unnamed, the toolkit took the
        // exe for a java.exe and gave it Java's options as the app's, and the check hung with no GPU context.
        argv.Add("-Djpackage.app-path=" + exe);
        Environment.SetEnvironmentVariable("TOOLKIT_SINGLE_FILE", exe);
        argv.AddRange(options);
        argv.Add(main);
        argv.AddRange(args);
        IntPtr jli = LoadLibraryEx(Path.Combine(bin, "jli.dll"), IntPtr.Zero, 0x00000008 /* LOAD_WITH_ALTERED_SEARCH_PATH */);
        if (jli == IntPtr.Zero) throw new IOException("could not load the Java runtime's jli.dll (error " + Marshal.GetLastWin32Error() + ")");
        IntPtr entry = GetProcAddress(jli, "JLI_Launch");
        if (entry == IntPtr.Zero) throw new IOException("the Java runtime has no JLI_Launch");
        var launch = (JliLaunch)Marshal.GetDelegateForFunctionPointer(entry, typeof(JliLaunch));
        var strings = argv.Select(a => Marshal.StringToHGlobalAnsi(a)).ToArray();
        IntPtr array = Marshal.AllocHGlobal(IntPtr.Size * (strings.Length + 1));
        for (int i = 0; i < strings.Length; i++) Marshal.WriteIntPtr(array, i * IntPtr.Size, strings[i]);
        Marshal.WriteIntPtr(array, strings.Length * IntPtr.Size, IntPtr.Zero);
        return launch(strings.Length, array, 0, IntPtr.Zero, 0, IntPtr.Zero, "dittoCAD", "0", "java", "java", 0, 1, 1, 0);
    }

    // Java <version> or newer, from JAVA_HOME or the first java.exe on PATH.
    static string FindJava(int version) {
        var homes = new List<string>();
        string javaHome = Environment.GetEnvironmentVariable("JAVA_HOME");
        if (!string.IsNullOrEmpty(javaHome)) homes.Add(javaHome);
        foreach (var dir in (Environment.GetEnvironmentVariable("PATH") ?? "").Split(';')) {
            try { if (dir.Length > 0 && File.Exists(Path.Combine(dir, "java.exe"))) homes.Add(Path.GetDirectoryName(Path.GetFullPath(dir))); } catch (Exception) { }
        }
        foreach (var h in homes) {
            string release = Path.Combine(h, "release");
            if (!File.Exists(release) || !File.Exists(Path.Combine(h, "bin", "jli.dll"))) continue;
            foreach (var line in File.ReadAllLines(release)) {
                if (!line.StartsWith("JAVA_VERSION=")) continue;
                string v = line.Substring(13).Trim('"');
                int major;
                if (int.TryParse(v.Split('.', '-', '+')[0], out major) && major >= version) return h;
            }
        }
        throw new IOException("this dittoCAD needs Java " + version + " or newer, found through JAVA_HOME or PATH, and none was found. The dittoCAD.exe with Java bundled needs nothing installed.");
    }

    static void ReadFully(Stream s, byte[] b) {
        int n = 0;
        while (n < b.Length) { int r = s.Read(b, n, b.Length - n); if (r <= 0) throw new EndOfStreamException(); n += r; }
    }

    // A read-only view of part of a stream: the zip inside this exe.
    sealed class Window : Stream {
        readonly Stream inner;
        readonly long start, length;
        long position;
        public Window(Stream inner, long start, long length) { this.inner = inner; this.start = start; this.length = length; }
        public override bool CanRead { get { return true; } }
        public override bool CanSeek { get { return true; } }
        public override bool CanWrite { get { return false; } }
        public override long Length { get { return length; } }
        public override long Position { get { return position; } set { position = value; } }
        public override void Flush() { }
        public override int Read(byte[] buffer, int offset, int count) {
            long left = length - position;
            if (left <= 0) return 0;
            if (count > left) count = (int)left;
            inner.Seek(start + position, SeekOrigin.Begin);
            int r = inner.Read(buffer, offset, count);
            position += r;
            return r;
        }
        public override long Seek(long offset, SeekOrigin origin) {
            position = origin == SeekOrigin.Begin ? offset : origin == SeekOrigin.Current ? position + offset : length + offset;
            return position;
        }
        public override void SetLength(long value) { throw new NotSupportedException(); }
        public override void Write(byte[] buffer, int offset, int count) { throw new NotSupportedException(); }
    }
}
