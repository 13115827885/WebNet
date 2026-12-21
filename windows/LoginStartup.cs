using System;
using System.IO;
using System.Reflection;
using System.Runtime.InteropServices;

namespace WebNet {
    // A visible shortcut in the current user's Startup folder. It is written
    // only by an explicit click. No service, elevated rights or scheduled task.
    internal sealed class LoginStartup {
        internal const string Flag="--startup";
        internal const string LinkName="WebNet (Startup).lnk";
        readonly string path,target;

        internal LoginStartup(string directory,string executable) {
            if(String.IsNullOrEmpty(directory) || !Path.IsPathRooted(directory))throw new IOException("找不到 Windows 启动文件夹。");
            path=Path.Combine(directory,LinkName);
            target=Path.GetFullPath(executable);
        }
        public static LoginStartup Current() {
            return new LoginStartup(Environment.GetFolderPath(Environment.SpecialFolder.Startup),Assembly.GetExecutingAssembly().Location);
        }
        public static bool IsLogin(string[] args) {return args!=null && args.Length==1 && args[0]==Flag;}
        static object Get(object obj,string property) {
            return obj.GetType().InvokeMember(property,BindingFlags.GetProperty,null,obj,null);
        }
        static void Put(object obj,string property,object value) {
            obj.GetType().InvokeMember(property,BindingFlags.SetProperty,null,obj,new object[]{value});
        }
        void WithLink(Action<object> action) {
            object shell=null,link=null;
            try {
                shell=Activator.CreateInstance(Type.GetTypeFromProgID("WScript.Shell",true));
                link=shell.GetType().InvokeMember("CreateShortcut",BindingFlags.InvokeMethod,null,shell,new object[]{path});
                action(link);
            } catch(Exception) {
                throw new IOException("无法访问启动快捷方式，请检查用户权限或 Windows 启动应用策略。");
            } finally {
                if(link!=null)Marshal.FinalReleaseComObject(link);
                if(shell!=null)Marshal.FinalReleaseComObject(shell);
            }
        }
        public bool Enabled {
            get {
                if(!File.Exists(path))return false;
                bool ours=false;
                WithLink(link=>ours=String.Equals(Convert.ToString(Get(link,"TargetPath")),target,StringComparison.OrdinalIgnoreCase)
                    && Convert.ToString(Get(link,"Arguments"))==Flag);
                if(!ours)throw new IOException("启动目录存在同名的其他快捷方式，WebNet 未修改它。");
                return true;
            }
        }
        public void Set(bool enabled) {
            if(Enabled==enabled)return;
            if(!enabled) {File.Delete(path);return;}
            if(!File.Exists(target))throw new IOException("找不到 WebNet 主程序。");
            Directory.CreateDirectory(Path.GetDirectoryName(path));
            WithLink(link=>{
                Put(link,"TargetPath",target);
                Put(link,"Arguments",Flag);
                Put(link,"WorkingDirectory",Path.GetDirectoryName(target));
                Put(link,"Description","登录 Windows 后最小化启动 WebNet");
                Put(link,"WindowStyle",7);
                link.GetType().InvokeMember("Save",BindingFlags.InvokeMethod,null,link,null);
            });
            if(!Enabled)throw new IOException("未能创建 WebNet 启动快捷方式。");
        }
    }
}
