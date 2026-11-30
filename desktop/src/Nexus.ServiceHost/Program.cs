using System.Diagnostics;
using Nexus.Desktop.Core.Server;
using Nexus.ServiceHost;

// Nexus.ServiceHost: keeps the Nexus server running on this PC.
//   Nexus.ServiceHost.exe              run in the foreground (or started by Windows as the "NexusServer" service)
//   Nexus.ServiceHost.exe install      register and start the Windows service (run as administrator)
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
    public static int Run(string command, string serviceName)
    {
        var exe = Environment.ProcessPath!;
        var steps = command == "install"
            ? new[]
            {
                $"create {serviceName} binPath= \"\\\"{exe}\\\"\" start= delayed-auto DisplayName= \"Nexus Media Server\"",
                $"description {serviceName} \"Runs the Nexus media server and restarts it if it stops.\"",
                $"failure {serviceName} reset= 86400 actions= restart/5000/restart/10000/restart/60000",
                $"start {serviceName}",
            }
            : new[] { $"stop {serviceName}", $"delete {serviceName}" };
        foreach (var step in steps)
        {
            using var sc = Process.Start(new ProcessStartInfo("sc.exe", step) { UseShellExecute = false })!;
            sc.WaitForExit();
            if (sc.ExitCode != 0 && !(command == "uninstall" && step.StartsWith("stop", StringComparison.Ordinal)))
            {
                Console.Error.WriteLine($"sc.exe {step} failed with code {sc.ExitCode}. Run this from an administrator terminal.");
                return sc.ExitCode;
            }
        }
        Console.WriteLine(command == "install"
            ? $"Installed and started the {serviceName} service. It starts with Windows."
            : $"Removed the {serviceName} service.");
        return 0;
    }
}
