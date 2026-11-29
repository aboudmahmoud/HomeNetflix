using System.Windows;
using System.Windows.Threading;
using Nexus.Desktop.Core;
using Nexus.Desktop.ViewModels;

namespace Nexus.Desktop;

public partial class App : Application
{
    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        DispatcherUnhandledException += OnUnhandled;
        LibVLCSharp.Shared.Core.Initialize();

        var shell = new Shell(AppSettings.Load());
        var window = new MainWindow(shell);
        MainWindow = window;
        window.Show();
        _ = shell.StartAsync();
    }

    private static void OnUnhandled(object sender, DispatcherUnhandledExceptionEventArgs e)
    {
        MessageBox.Show(e.Exception.Message, "Nexus", MessageBoxButton.OK, MessageBoxImage.Error);
        e.Handled = true;
    }
}
