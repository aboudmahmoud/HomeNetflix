using System.ComponentModel;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using Nexus.Desktop.ViewModels;

namespace Nexus.Desktop;

public partial class MainWindow : Window
{
    private readonly Shell _shell;

    public MainWindow(Shell shell)
    {
        InitializeComponent();
        _shell = shell;
        DataContext = shell;
        shell.PlayRequested = OpenPlayer;
        shell.PropertyChanged += OnShellChanged;
        Loaded += (_, _) => ServerBox.Focus();
    }

    private void OnShellChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName != nameof(Shell.NavKey)) return;
        RadioButton? active = _shell.NavKey switch
        {
            "home" => NavHome,
            "movies" => NavMovies,
            "shows" => NavShows,
            "anime" => NavAnime,
            "libraries" => NavLibraries,
            "server" => NavServer,
            _ => null,
        };
        foreach (var nav in new[] { NavHome, NavMovies, NavShows, NavAnime, NavLibraries, NavServer })
        {
            nav.IsChecked = ReferenceEquals(nav, active);
        }
    }

    private void OpenPlayer(long itemId, long? startPositionMs, long? fileId)
    {
        var player = new PlayerWindow(_shell, itemId, startPositionMs, fileId) { Owner = this };
        player.Closed += (_, _) =>
        {
            Activate();
            _shell.Returned();
        };
        player.Show();
    }

    protected override void OnPreviewKeyDown(KeyEventArgs e)
    {
        base.OnPreviewKeyDown(e);
        if (!_shell.IsConnected) return;
        if (e.Key == Key.F && Keyboard.Modifiers == ModifierKeys.Control)
        {
            SearchBox.Focus();
            SearchBox.SelectAll();
            e.Handled = true;
        }
        else if (e.SystemKey == Key.Left && Keyboard.Modifiers == ModifierKeys.Alt || e.Key == Key.BrowserBack)
        {
            _shell.GoBackCommand.Execute(null);
            e.Handled = true;
        }
        else if (e.Key == Key.Escape && SearchBox.IsKeyboardFocused)
        {
            _shell.SearchText = "";
            Keyboard.ClearFocus();
            e.Handled = true;
        }
    }

    protected override void OnMouseUp(MouseButtonEventArgs e)
    {
        base.OnMouseUp(e);
        if (e.ChangedButton == MouseButton.XButton1)
        {
            _shell.GoBackCommand.Execute(null);
        }
    }
}
