// What scripts/windows-msi.ps1 and scripts/windows-installer/check.ps1 need of
// Windows and PowerShell has no command for: the installer's database, the
// resources of a program, the header of a program, a program that hangs, and a
// registry and folders too large to walk in PowerShell. Loaded with Add-Type.
//
// The database is opened through msi.dll and not through its COM object, whose
// handles live until the garbage collector comes round: the file has to be free
// the moment signtool wants it.
using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.IO;
using System.IO.Compression;
using System.Runtime.InteropServices;
using System.Text;
using Microsoft.Win32;

namespace GhostlaneInstaller
{
    public sealed class Database : IDisposable
    {
        [DllImport("msi.dll", CharSet = CharSet.Unicode, ExactSpelling = true)]
        static extern uint MsiOpenDatabaseW(string path, IntPtr persist, out uint database);
        [DllImport("msi.dll", CharSet = CharSet.Unicode, ExactSpelling = true)]
        static extern uint MsiDatabaseOpenViewW(uint database, string query, out uint view);
        [DllImport("msi.dll", ExactSpelling = true)]
        static extern uint MsiViewExecute(uint view, uint record);
        [DllImport("msi.dll", ExactSpelling = true)]
        static extern uint MsiViewFetch(uint view, out uint record);
        [DllImport("msi.dll", ExactSpelling = true)]
        static extern uint MsiViewModify(uint view, int mode, uint record);
        [DllImport("msi.dll", ExactSpelling = true)]
        static extern uint MsiCreateRecord(uint fields);
        [DllImport("msi.dll", ExactSpelling = true)]
        static extern uint MsiRecordGetFieldCount(uint record);
        [DllImport("msi.dll", CharSet = CharSet.Unicode, ExactSpelling = true)]
        static extern uint MsiRecordSetStringW(uint record, uint field, string value);
        [DllImport("msi.dll", ExactSpelling = true)]
        static extern uint MsiRecordSetInteger(uint record, uint field, int value);
        [DllImport("msi.dll", CharSet = CharSet.Unicode, ExactSpelling = true)]
        static extern uint MsiRecordSetStreamW(uint record, uint field, string file);
        [DllImport("msi.dll", CharSet = CharSet.Unicode, ExactSpelling = true)]
        static extern uint MsiRecordGetStringW(uint record, uint field, [Out] char[] value, ref uint size);
        [DllImport("msi.dll", ExactSpelling = true)]
        static extern uint MsiRecordReadStream(uint record, uint field, [Out] byte[] data, ref uint size);
        [DllImport("msi.dll", ExactSpelling = true)]
        static extern uint MsiDatabaseCommit(uint database);
        [DllImport("msi.dll", CharSet = CharSet.Unicode, ExactSpelling = true)]
        static extern uint MsiGetSummaryInformationW(uint database, string path, uint updates, out uint summary);
        [DllImport("msi.dll", CharSet = CharSet.Unicode, ExactSpelling = true)]
        static extern uint MsiSummaryInfoSetPropertyW(uint summary, uint property, uint type, int number, IntPtr time, string text);
        [DllImport("msi.dll", ExactSpelling = true)]
        static extern uint MsiSummaryInfoPersist(uint summary);
        [DllImport("msi.dll", ExactSpelling = true)]
        static extern uint MsiCloseHandle(uint handle);

        const uint MoreData = 234, NoMoreItems = 259;
        const int ModifyUpdate = 2;
        const uint PackageCodeProperty = 9, TextType = 30;

        uint database;

        public Database(string path, bool write)
        {
            Check(MsiOpenDatabaseW(path, new IntPtr(write ? 1 : 0), out database), "open " + path);
        }

        public void Dispose()
        {
            if (database != 0) MsiCloseHandle(database);
            database = 0;
        }

        static void Check(uint code, string what)
        {
            if (code != 0) throw new InvalidOperationException("Windows Installer could not " + what + ": " + code + ", " + new Win32Exception((int)code).Message);
        }

        static uint Record(object[] values)
        {
            if (values == null || values.Length == 0) return 0;
            uint record = MsiCreateRecord((uint)values.Length);
            if (record == 0) throw new InvalidOperationException("Windows Installer made no record");
            for (uint i = 0; i < values.Length; i++)
            {
                object value = values[i];
                if (value is int) Check(MsiRecordSetInteger(record, i + 1, (int)value), "set a number");
                else Check(MsiRecordSetStringW(record, i + 1, value == null ? null : value.ToString()), "set a text");
            }
            return record;
        }

        // Runs `query` with `values` for its question marks and hands each row to `row`.
        void Each(string query, object[] values, Action<uint, uint> row)
        {
            uint view, record = 0;
            Check(MsiDatabaseOpenViewW(database, query, out view), "read " + query);
            try
            {
                record = Record(values);
                Check(MsiViewExecute(view, record), "run " + query);
                while (row != null)
                {
                    uint found;
                    uint code = MsiViewFetch(view, out found);
                    if (code == NoMoreItems) break;
                    Check(code, "fetch from " + query);
                    try { row(view, found); } finally { MsiCloseHandle(found); }
                }
            }
            finally
            {
                if (record != 0) MsiCloseHandle(record);
                MsiCloseHandle(view);
            }
        }

        static string Text(uint record, uint field)
        {
            char[] text = new char[4096];
            uint size = (uint)text.Length;
            uint code = MsiRecordGetStringW(record, field, text, ref size);
            if (code == MoreData)
            {
                size++;
                text = new char[size];
                code = MsiRecordGetStringW(record, field, text, ref size);
            }
            Check(code, "read a field");
            return new string(text, 0, (int)size);
        }

        static byte[] Bytes(uint record, uint field)
        {
            using (MemoryStream all = new MemoryStream())
            {
                byte[] part = new byte[65536];
                while (true)
                {
                    uint size = (uint)part.Length;
                    Check(MsiRecordReadStream(record, field, part, ref size), "read a stream");
                    if (size == 0) return all.ToArray();
                    all.Write(part, 0, (int)size);
                }
            }
        }

        // The rows of a query, every field as text: a number as its digits, a null as an empty text.
        public string[][] Rows(string query, params object[] values)
        {
            List<string[]> rows = new List<string[]>();
            Each(query, values, delegate (uint view, uint record)
            {
                string[] row = new string[MsiRecordGetFieldCount(record)];
                for (uint i = 0; i < row.Length; i++) row[i] = Text(record, i + 1);
                rows.Add(row);
            });
            return rows.ToArray();
        }

        // The one stream a query names; null when it names none.
        public byte[] Stream(string query, params object[] values)
        {
            byte[] found = null;
            Each(query, values, delegate (uint view, uint record) { found = Bytes(record, 1); });
            return found;
        }

        public void Run(string query, params object[] values)
        {
            Each(query, values, null);
        }

        // Puts a file in the place of the stream `name` of the table Binary.
        public void ReplaceBinary(string name, string file)
        {
            int count = 0;
            Each("SELECT `Name`, `Data` FROM `Binary` WHERE `Name` = ?", new object[] { name }, delegate (uint view, uint record)
            {
                Check(MsiRecordSetStreamW(record, 2, file), "read " + file);
                Check(MsiViewModify(view, ModifyUpdate, record), "write " + name);
                count++;
            });
            if (count != 1) throw new InvalidOperationException("the table Binary has " + count + " rows named " + name);
        }

        // Windows takes two packages with one package code for the same file.
        public void SetPackageCode(string code)
        {
            uint summary;
            Check(MsiGetSummaryInformationW(database, null, 1, out summary), "open the summary");
            try
            {
                Check(MsiSummaryInfoSetPropertyW(summary, PackageCodeProperty, TextType, 0, IntPtr.Zero, code), "set the package code");
                Check(MsiSummaryInfoPersist(summary), "write the summary");
            }
            finally { MsiCloseHandle(summary); }
        }

        public void Commit()
        {
            Check(MsiDatabaseCommit(database), "write the package");
        }
    }

    // The RCDATA resources of a program: jpackage's EXE is a small program with the MSI in one of them.
    public static class Resources
    {
        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, ExactSpelling = true, SetLastError = true)]
        static extern IntPtr LoadLibraryExW(string file, IntPtr zero, uint flags);
        [DllImport("kernel32.dll", ExactSpelling = true)]
        static extern bool FreeLibrary(IntPtr module);
        delegate bool LanguageFound(IntPtr module, IntPtr type, IntPtr name, ushort language, IntPtr parameter);
        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, ExactSpelling = true, SetLastError = true)]
        static extern bool EnumResourceLanguagesW(IntPtr module, IntPtr type, string name, LanguageFound found, IntPtr parameter);
        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, ExactSpelling = true, SetLastError = true)]
        static extern IntPtr FindResourceExW(IntPtr module, IntPtr type, string name, ushort language);
        [DllImport("kernel32.dll", ExactSpelling = true, SetLastError = true)]
        static extern uint SizeofResource(IntPtr module, IntPtr resource);
        [DllImport("kernel32.dll", ExactSpelling = true, SetLastError = true)]
        static extern IntPtr LoadResource(IntPtr module, IntPtr resource);
        [DllImport("kernel32.dll", ExactSpelling = true)]
        static extern IntPtr LockResource(IntPtr data);
        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, ExactSpelling = true, SetLastError = true)]
        static extern IntPtr BeginUpdateResourceW(string file, bool deleteExisting);
        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, ExactSpelling = true, SetLastError = true)]
        static extern bool UpdateResourceW(IntPtr update, IntPtr type, string name, ushort language, byte[] data, uint size);
        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, ExactSpelling = true, SetLastError = true)]
        static extern bool EndUpdateResourceW(IntPtr update, bool discard);
        [DllImport("kernel32.dll", EntryPoint = "UpdateResourceW", ExactSpelling = true, SetLastError = true)]
        static extern bool UpdateNumberedResourceW(IntPtr update, IntPtr type, IntPtr name, ushort language, byte[] data, uint size);

        static readonly IntPtr RcData = new IntPtr(10);
        const uint AsDataFile = 2, AsImageResource = 32;

        static Exception Failed(string what)
        {
            int code = Marshal.GetLastWin32Error();
            return new InvalidOperationException("Windows could not " + what + ": " + code + ", " + new Win32Exception(code).Message);
        }

        // The resource `name`, refused unless the file holds it once and in no language:
        // the program asks Windows for "the one", and a second would be a second package.
        public static byte[] Read(string file, string name)
        {
            IntPtr module = LoadLibraryExW(file, IntPtr.Zero, AsDataFile | AsImageResource);
            if (module == IntPtr.Zero) throw Failed("open " + file);
            try
            {
                List<ushort> languages = new List<ushort>();
                LanguageFound found = delegate (IntPtr m, IntPtr t, IntPtr n, ushort language, IntPtr p) { languages.Add(language); return true; };
                EnumResourceLanguagesW(module, RcData, name, found, IntPtr.Zero);
                GC.KeepAlive(found);
                if (languages.Count != 1 || languages[0] != 0)
                    throw new InvalidOperationException(file + " holds " + name + " in " + languages.Count + " languages (" + string.Join(", ", languages) + "), not once in the neutral one");
                IntPtr resource = FindResourceExW(module, RcData, name, 0);
                if (resource == IntPtr.Zero) throw Failed("find " + name + " in " + file);
                uint size = SizeofResource(module, resource);
                IntPtr data = LockResource(LoadResource(module, resource));
                if (size == 0 || data == IntPtr.Zero) throw Failed("read " + name + " of " + file);
                byte[] bytes = new byte[size];
                Marshal.Copy(data, bytes, 0, (int)size);
                return bytes;
            }
            finally { FreeLibrary(module); }
        }

        // Writes every resource a plan of scripts/windows-version.py names: one a line, type,
        // name, language and the file that holds its bytes. All of them or none.
        public static void Write(string file, string plan)
        {
            IntPtr update = BeginUpdateResourceW(file, false);
            if (update == IntPtr.Zero) throw Failed("open " + file + " to write");
            bool done = false;
            try
            {
                foreach (string line in File.ReadAllLines(plan))
                {
                    string[] field = line.Split('\t');
                    byte[] data = File.ReadAllBytes(field[3]);
                    if (!UpdateNumberedResourceW(update, new IntPtr(int.Parse(field[0])), new IntPtr(int.Parse(field[1])), ushort.Parse(field[2]), data, (uint)data.Length))
                        throw Failed("write resource " + field[0] + "/" + field[1] + " of " + file);
                }
                done = true;
            }
            finally
            {
                if (!done) EndUpdateResourceW(update, true);
            }
            if (!EndUpdateResourceW(update, false)) throw Failed("write " + file);
        }

        public static void Replace(string file, string name, byte[] data)
        {
            IntPtr update = BeginUpdateResourceW(file, false);
            if (update == IntPtr.Zero) throw Failed("open " + file + " to write");
            if (!UpdateResourceW(update, RcData, name, 0, data, (uint)data.Length))
            {
                Exception why = Failed("replace " + name + " in " + file);
                EndUpdateResourceW(update, true);
                throw why;
            }
            if (!EndUpdateResourceW(update, false)) throw Failed("write " + file);
        }
    }

    public sealed class Program
    {
        public string Name;
        public byte[] Bytes;

        // The size of the signature a program carries in itself: 0 with none, -1 for what is no program.
        // Windows also calls a file signed when a catalogue of the machine names its hash.
        public static int SignatureSize(byte[] bytes)
        {
            if (bytes == null || bytes.Length < 64 || bytes[0] != 'M' || bytes[1] != 'Z') return -1;
            int header = BitConverter.ToInt32(bytes, 60);
            if (header < 0 || (long)header + 24 + 144 > bytes.Length) return -1;
            if (bytes[header] != 'P' || bytes[header + 1] != 'E' || bytes[header + 2] != 0 || bytes[header + 3] != 0) return -1;
            int directories = header + 24 + (BitConverter.ToUInt16(bytes, header + 24) == 0x20b ? 112 : 96);
            return BitConverter.ToInt32(bytes, directories + 4 * 8 + 4);
        }

        // Every program in `bytes`: itself, or what an archive holds at any depth. By content, not by name.
        public static void Find(string name, byte[] bytes, List<Program> found)
        {
            if (SignatureSize(bytes) >= 0)
            {
                found.Add(new Program { Name = name, Bytes = bytes });
                return;
            }
            if (bytes.Length < 4 || bytes[0] != 'P' || bytes[1] != 'K' || bytes[2] != 3 || bytes[3] != 4) return;
            using (ZipArchive archive = new ZipArchive(new MemoryStream(bytes), ZipArchiveMode.Read))
            {
                foreach (ZipArchiveEntry entry in archive.Entries)
                {
                    if (entry.Length < 4) continue;
                    using (Stream stream = entry.Open())
                    using (MemoryStream inside = new MemoryStream())
                    {
                        stream.CopyTo(inside);
                        Find(name + "!" + entry.FullName, inside.ToArray(), found);
                    }
                }
            }
        }
    }

    public static class Processes
    {
        [DllImport("kernel32.dll", ExactSpelling = true, SetLastError = true)]
        static extern IntPtr OpenProcess(uint access, bool inherit, int id);
        [DllImport("kernel32.dll", ExactSpelling = true)]
        static extern bool CloseHandle(IntPtr handle);
        [DllImport("ntdll.dll", ExactSpelling = true)]
        static extern int NtSuspendProcess(IntPtr process);

        // A program that answers nobody, as one that hangs.
        public static void Suspend(int id)
        {
            IntPtr process = OpenProcess(0x0800, false, id);
            if (process == IntPtr.Zero) throw new Win32Exception(Marshal.GetLastWin32Error());
            try
            {
                int status = NtSuspendProcess(process);
                if (status != 0) throw new InvalidOperationException("the process " + id + " was not suspended: 0x" + status.ToString("x8"));
            }
            finally { CloseHandle(process); }
        }
    }

    public static class Search
    {
        // Every key and value below `path` whose key, name or text holds one of `words`.
        public static string[] Registry(RegistryHive hive, string path, string[] words)
        {
            List<string> found = new List<string>();
            using (RegistryKey root = RegistryKey.OpenBaseKey(hive, RegistryView.Registry64))
            using (RegistryKey key = root.OpenSubKey(path))
            {
                if (key != null) Walk(key, words, found);
            }
            return found.ToArray();
        }

        // Every file and folder below `path` whose path holds one of `words`. Links are not
        // followed: ProgramData holds one to itself.
        public static string[] Files(string path, string[] words)
        {
            EnumerationOptions options = new EnumerationOptions
            {
                IgnoreInaccessible = true,
                RecurseSubdirectories = true,
                AttributesToSkip = FileAttributes.ReparsePoint
            };
            List<string> found = new List<string>();
            foreach (string entry in Directory.EnumerateFileSystemEntries(path, "*", options))
                if (Holds(entry, words)) found.Add(entry);
            return found.ToArray();
        }

        static bool Holds(string text, string[] words)
        {
            if (string.IsNullOrEmpty(text)) return false;
            foreach (string word in words)
                if (text.IndexOf(word, StringComparison.OrdinalIgnoreCase) >= 0) return true;
            return false;
        }

        static void Walk(RegistryKey key, string[] words, List<string> found)
        {
            // The last part only: a key below one of ours would be named once for itself and once for each parent.
            string name = key.Name.Substring(key.Name.LastIndexOf('\\') + 1);
            if (Holds(name, words)) found.Add(key.Name);
            foreach (string value in key.GetValueNames())
            {
                object data;
                try { data = key.GetValue(value, null, RegistryValueOptions.DoNotExpandEnvironmentNames); }
                catch (Exception) { continue; }
                string text = data is string[] ? string.Join("|", (string[])data)
                    : data is byte[] ? Encoding.Unicode.GetString((byte[])data)
                    : Convert.ToString(data);
                if (!Holds(value, words) && !Holds(text, words)) continue;
                if (data is byte[]) text = "(binary)";
                found.Add(key.Name + " : " + (value.Length == 0 ? "(default)" : value) + " = " + (text.Length > 200 ? text.Substring(0, 200) : text));
            }
            foreach (string child in key.GetSubKeyNames())
            {
                // What even an administrator may not open is not the app's.
                try
                {
                    using (RegistryKey sub = key.OpenSubKey(child))
                        if (sub != null) Walk(sub, words, found);
                }
                catch (System.Security.SecurityException) { }
                catch (UnauthorizedAccessException) { }
                catch (IOException) { }
            }
        }
    }
}
