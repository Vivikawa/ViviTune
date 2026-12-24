using System;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

namespace ViviTune.Windows
{
    public class Runner : ISingBox, IDisposable
    {
        readonly string _exe;
        SafeFileHandle? _job;
        Process? _p;

        public event Action<string>? Line;
        public event Action? Exited;

        public bool Running
        {
            get
            {
                var process = _p;
                try { return process is { HasExited: false }; }
                catch (InvalidOperationException) when (process != _p) { return false; }
            }
        }

        public Runner(string singBoxExe)
        {
            _exe = singBoxExe;
        }

        public void Start(string configPath)
        {
            if (!File.Exists(_exe)) throw new FileNotFoundException("Не найден sing-box.exe рядом с программой", _exe);
            if (Running) throw new InvalidOperationException("Движок уже запущен.");
            Stop();
            var psi = new ProcessStartInfo(_exe, "run --disable-color -c \"" + configPath + "\"") // без ANSI: лог показываем и копируем как текст
            {
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                WorkingDirectory = Path.GetDirectoryName(configPath)
            };
            var p = new Process { StartInfo = psi, EnableRaisingEvents = true };
            DataReceivedEventHandler onLine = (s, e) => { if (e.Data != null) Line?.Invoke(e.Data); };
            p.OutputDataReceived += onLine;
            p.ErrorDataReceived += onLine;
            p.Exited += (s, e) => Exited?.Invoke();
            bool started = false;
            try
            {
                _job = CreateJob();
                started = p.Start();
                if (!AssignProcessToJobObject(_job, p.Handle))
                {
                    var error = new System.ComponentModel.Win32Exception();
                    if (!p.HasExited) throw error;
                }
                p.BeginOutputReadLine();
                p.BeginErrorReadLine();
                _p = p;
            }
            catch
            {
                _job?.Dispose();
                try { if (started && !p.HasExited) { p.Kill(); p.WaitForExit(3000); } }
                finally { p.Dispose(); }
                throw;
            }
        }

        public void Stop()
        {
            var p = _p;
            _job?.Dispose(); // KILL_ON_JOB_CLOSE, включая дочерние процессы
            if (p == null) return;
            if (!p.HasExited && !p.WaitForExit(3000))
            {
                Line?.Invoke("Движок не остановился вовремя. Повторная остановка.");
                try { p.Kill(); p.WaitForExit(3000); }
                catch (Exception e) { Line?.Invoke("Ошибка остановки: " + e.Message); }
                if (!p.HasExited) { Line?.Invoke("Движок всё ещё работает."); return; }
            }
            _p = null;
            p.Dispose();
        }

        public void Dispose() => Stop();

        static SafeFileHandle CreateJob()
        {
            var job = CreateJobObject(IntPtr.Zero, null);
            if (job.IsInvalid) throw new System.ComponentModel.Win32Exception();
            var info = new JOBOBJECT_EXTENDED_LIMIT_INFORMATION();
            info.BasicLimitInformation.LimitFlags = 0x2000; // JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
            int size = Marshal.SizeOf(typeof(JOBOBJECT_EXTENDED_LIMIT_INFORMATION));
            IntPtr ptr = Marshal.AllocHGlobal(size);
            try
            {
                Marshal.StructureToPtr(info, ptr, false);
                if (!SetInformationJobObject(job, 9, ptr, (uint)size)) throw new System.ComponentModel.Win32Exception();
            }
            catch { job.Dispose(); throw; }
            finally { Marshal.FreeHGlobal(ptr); }
            return job;
        }

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern SafeFileHandle CreateJobObject(IntPtr attrs, string? name);
        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool SetInformationJobObject(SafeFileHandle job, int infoClass, IntPtr info, uint size);
        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool AssignProcessToJobObject(SafeFileHandle job, IntPtr process);

        [StructLayout(LayoutKind.Sequential)]
        struct JOBOBJECT_BASIC_LIMIT_INFORMATION
        {
            public long PerProcessUserTimeLimit;
            public long PerJobUserTimeLimit;
            public uint LimitFlags;
            public UIntPtr MinimumWorkingSetSize;
            public UIntPtr MaximumWorkingSetSize;
            public uint ActiveProcessLimit;
            public UIntPtr Affinity;
            public uint PriorityClass;
            public uint SchedulingClass;
        }

        [StructLayout(LayoutKind.Sequential)]
        struct IO_COUNTERS
        {
            public ulong ReadOperationCount, WriteOperationCount, OtherOperationCount;
            public ulong ReadTransferCount, WriteTransferCount, OtherTransferCount;
        }

        [StructLayout(LayoutKind.Sequential)]
        struct JOBOBJECT_EXTENDED_LIMIT_INFORMATION
        {
            public JOBOBJECT_BASIC_LIMIT_INFORMATION BasicLimitInformation;
            public IO_COUNTERS IoCounters;
            public UIntPtr ProcessMemoryLimit;
            public UIntPtr JobMemoryLimit;
            public UIntPtr PeakProcessMemoryUsed;
            public UIntPtr PeakJobMemoryUsed;
        }
    }
}
