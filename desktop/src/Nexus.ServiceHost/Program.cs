using System.Diagnostics;
using Nexus.Desktop.Core.Server;
using Nexus.ServiceHost;

// Nexus.ServiceHost: keeps the Nexus server running on this PC.
//   Nexus.ServiceHost.exe              run in the foreground (or started by Windows as the "NexusServer" service)
//   Nexus.ServiceHost.exe install      register and start the Windows service and open the port to the local
//                                      network in the firewall (run as administrator)
//   Nexus.ServiceHost.exe uninstall    stop and remove the Windows service (run as administrator)

const string ServiceName = "NexusServer";

if (args.Length > 0 && args[0] is "install" or "uninstall")
{
    return ServiceCommands.Run(args[0], ServiceName);
}

var launch = ServerLocator.ForThisPc().Find(AppContext.BaseDirectory, out var problem);
if (launch is null)
{
    Console.Error.WriteLine(problem);
    return 2;
}

// One host per PC: a second copy (e.g. "Start server" clicked twice) exits immediately.
using var single = new Mutex(initiallyOwned: true, @"Global\NexusServiceHost", out var isFirst);
if (!isFirst)
{
    Console.Error.WriteLine("The Nexus service host is already running.");
    return 1;
}

var builder = Host.CreateApplicationBuilder(args);
builder.Services.AddWindowsService(o => o.ServiceName = ServiceName);
builder.Services.AddSingleton(launch);
builder.Services.AddHostedService<ServerSupervisor>();
builder.Logging.AddProvider(new FileLoggerProvider(Path.Combine(launch.DataDir, "logs", "servicehost.log")));
builder.Services.Configure<HostOptions>(o => o.ShutdownTimeout = TimeSpan.FromSeconds(30));

await builder.Build().RunAsync();
return 0;

internal static class ServiceCommands
{
    private const string FirewallRule = "Nexus Media Server";

    public static int Run(string command, string serviceName)
    {
        var exe = Environment.ProcessPath!;
        // Resolved now, in the installing user's session: the service runs as Local System, which has another
        // profile (no JAVA_HOME, PATH entries or winget FFmpeg of this user), so it is handed these exact paths.
        var launch = ServerLocator.ForThisPc().Find(AppContext.BaseDirectory, out var problem);
        if (command == "install" && launch is null)
        {
            Console.Error.WriteLine(problem);
            return 2;
        }
        var port = launch?.Port ?? ServerLocator.DefaultPort;
        // Phones, TVs and laptops on the home network reach the server on its port; the rule only admits devices on
        // this PC's own subnet, and covers every network type (Windows often files a home router as "Public").
        var steps = command == "install"
            ? new (string Exe, string Args)[]
            {
                ("sc.exe", $"create {serviceName} binPath= \"\\\"{exe}\\\"\" start= delayed-auto DisplayName= \"Nexus Media Server\""),
                ("sc.exe", $"description {serviceName} \"Runs the Nexus media server and restarts it if it stops.\""),
                ("sc.exe", $"failure {serviceName} reset= 86400 actions= restart/5000/restart/10000/restart/60000"),
                ("netsh.exe", $"advfirewall firewall delete rule name=\"{FirewallRule}\""),
                ("netsh.exe", $"advfirewall firewall add rule name=\"{FirewallRule}\" dir=in action=allow protocol=TCP localport={port} remoteip=localsubnet profile=any"),
                ("sc.exe", $"start {serviceName}"),
            }
            : new (string Exe, string Args)[]
            {
                ("sc.exe", $"stop {serviceName}"),
                ("sc.exe", $"delete {serviceName}"),
                ("netsh.exe", $"advfirewall firewall delete rule name=\"{FirewallRule}\""),
            };
        foreach (var (tool, step) in steps)
        {
            using var process = Process.Start(new ProcessStartInfo(tool, step) { UseShellExecute = false })!;
            process.WaitForExit();
            var optional = step.StartsWith("stop", StringComparison.Ordinal) || step.Contains("delete rule", StringComparison.Ordinal);
            if (process.ExitCode != 0 && !optional)
            {
                Console.Error.WriteLine($"{tool} {step} failed with code {process.ExitCode}. Run this from an administrator terminal.");
                return process.ExitCode;
            }
            if (step.StartsWith("create", StringComparison.Ordinal))
            {
                using var key = Microsoft.Win32.Registry.LocalMachine.OpenSubKey($@"SYSTEM\CurrentControlSet\Services\{serviceName}", writable: true)!;
                key.SetValue("Environment", launch!.AsEnvironment().ToArray(), Microsoft.Win32.RegistryValueKind.MultiString);
            }
        }
        if (command == "install")
        {
            Console.WriteLine($"Java:   {launch!.JavaPath}");
            Console.WriteLine($"Server: {launch.JarPath}");
            Console.WriteLine($"Data:   {launch.DataDir}");
            Console.WriteLine($"FFmpeg: {launch.FfmpegDir ?? "not found (no thumbnails or video details until FFmpeg is installed)"}");
        }
        Console.WriteLine(command == "install"
            ? $"Installed and started the {serviceName} service (it starts with Windows) and allowed devices on this network to reach port {port}."
            : $"Removed the {serviceName} service and its firewall rule.");
        return 0;
    }
}
