using System.Windows;
using System.Windows.Threading;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Nexus.Desktop.Core;
using Nexus.Desktop.Core.Api;

namespace Nexus.Desktop.ViewModels;

/// <summary>
/// The main window's state: which server, which page, the back stack and the search box. Pages call back into it
/// to navigate or start playback.
/// </summary>
public sealed partial class Shell : ObservableObject
{
    private readonly Stack<PageViewModel> _back = new();
    private readonly DispatcherTimer _searchDebounce;
    private bool _libraryChanged;

    public Shell(AppSettings settings)
    {
        Settings = settings;
        Api = new NexusClient(AppSettings.NormalizeServerUrl(settings.ServerUrl) ?? new Uri(AppSettings.DefaultServer));
        _searchDebounce = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(300) };
        _searchDebounce.Tick += (_, _) =>
        {
            _searchDebounce.Stop();
            ShowSearch();
        };
    }

    public AppSettings Settings { get; }
    public NexusClient Api { get; private set; }

    /// <summary>Set by the main window: opens the player for an item.</summary>
    public Action<long, long?, long?>? PlayRequested { get; set; }

    [ObservableProperty] private PageViewModel? _current;
    [ObservableProperty] private string? _navKey;
    [ObservableProperty] private string _searchText = "";
    [ObservableProperty] private bool _canGoBack;
    [ObservableProperty] private string _serverLabel = "";
    [ObservableProperty] private bool _isConnected;
    [ObservableProperty] private string? _connectError;
    [ObservableProperty] private string _serverInput = "";
    [ObservableProperty] private bool _isConnecting;

    // ------------------------------------------------------------ connection

    /// <summary>Checks the saved server; shows the connect screen if it does not answer.</summary>
    public async Task StartAsync()
    {
        ServerInput = AppSettings.Describe(Api.BaseAddress);
        await ConnectAsync();
    }

    [RelayCommand]
    private async Task ConnectAsync()
    {
        var uri = AppSettings.NormalizeServerUrl(ServerInput);
        if (uri is null)
        {
            ConnectError = "Enter the server PC's name or IP address, for example 192.168.1.20.";
            return;
        }
        IsConnecting = true;
        ConnectError = null;
        var client = uri == Api.BaseAddress ? Api : new NexusClient(uri);
        try
        {
            var info = await client.InfoAsync();
            if (!ReferenceEquals(client, Api))
            {
                Api.Dispose();
                Api = client;
            }
            Settings.ServerUrl = uri.ToString();
            Settings.Save();
            ServerLabel = info.ServerName;
            IsConnected = true;
            _back.Clear();
            Navigate("home");
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            if (!ReferenceEquals(client, Api)) client.Dispose();
            IsConnected = false;
            ConnectError = $"No Nexus server answered at {AppSettings.Describe(uri)}. " +
                           "Check that the server is running and that this PC is on the same network.";
        }
        finally
        {
            IsConnecting = false;
        }
    }

    /// <summary>The connect screen offers to start the server when it is set to this PC and the server files are here.</summary>
    public bool CanStartLocalServer =>
        AppSettings.NormalizeServerUrl(ServerInput) is { IsLoopback: true } && ServerControl.CanStart;

    partial void OnServerInputChanged(string value) => OnPropertyChanged(nameof(CanStartLocalServer));

    [RelayCommand]
    private async Task StartLocalServerAsync()
    {
        var problem = ServerControl.Start();
        if (problem is not null)
        {
            ConnectError = problem;
            return;
        }
        IsConnecting = true;
        ConnectError = null;
        var uri = AppSettings.NormalizeServerUrl(ServerInput)!;
        using var probe = new NexusClient(uri);
        for (var i = 0; i < 60 && !await probe.IsHealthyAsync(); i++)
        {
            await Task.Delay(2000);
        }
        IsConnecting = false;
        await ConnectAsync();
    }

    [RelayCommand]
    private void ChangeServer()
    {
        IsConnected = false;
        ConnectError = null;
        Current = null;
    }

    // ------------------------------------------------------------ navigation

    [RelayCommand]
    public void Navigate(string key)
    {
        PageViewModel page = key switch
        {
            "movies" => new FolderViewModel(this, key, "Movies", "MOVIES", null, null),
            "shows" => new FolderViewModel(this, key, "TV Shows", "SHOWS", null, null),
            "anime" => new FolderViewModel(this, key, "Anime", "ANIME", null, null),
            "libraries" => new LibrariesViewModel(this, startAdding: false),
            "server" => new DashboardViewModel(this),
            _ => new HomeViewModel(this),
        };
        if (key != "search") SearchText = "";
        Show(page);
    }

    public void OpenTitle(long id) => Show(new TitleViewModel(this, id));

    public void Play(long itemId, long? startPositionMs, long? fileId = null) =>
        PlayRequested?.Invoke(itemId, startPositionMs, fileId);

    public void OpenFolder(string navKey, string title, string kind, long rootId, string path) =>
        Show(new FolderViewModel(this, navKey, title, kind, rootId, path));

    [RelayCommand]
    private void GoBack()
    {
        if (_back.Count == 0) return;
        Activate(_back.Pop(), refresh: true);
    }

    /// <summary>Called after playback or a finished scan: pages refresh when next shown.</summary>
    public void LibraryChanged() => _libraryChanged = true;

    /// <summary>Called when the player closes: refresh the current page (progress, continue watching).</summary>
    public void Returned()
    {
        if (Current is not null and not LibrariesViewModel and not DashboardViewModel) _ = Current.RefreshAsync();
    }

    private void Show(PageViewModel page)
    {
        if (Current is not null)
        {
            // Keep one entry per tab: going Home → Movies → Home should not stack up.
            if (Current is SearchViewModel && page is SearchViewModel)
            {
                // replace search results in place
            }
            else
            {
                _back.Push(Current);
            }
        }
        Activate(page, refresh: true);
    }

    private void Activate(PageViewModel page, bool refresh)
    {
        if (Current is LibrariesViewModel oldLibraries) oldLibraries.Stop();
        if (Current is DashboardViewModel oldDashboard) oldDashboard.Stop();
        Current = page;
        NavKey = page.NavKey;
        CanGoBack = _back.Count > 0;
        if (page is LibrariesViewModel libraries) libraries.Start();
        if (page is DashboardViewModel dashboard) dashboard.Start();
        if (refresh || _libraryChanged)
        {
            _libraryChanged = false;
            _ = page.RefreshAsync();
        }
    }

    partial void OnSearchTextChanged(string value)
    {
        _searchDebounce.Stop();
        if (value.Trim().Length > 0) _searchDebounce.Start();
    }

    private void ShowSearch()
    {
        if (Current is SearchViewModel search)
        {
            search.Query = SearchText;
            _ = search.RefreshAsync();
        }
        else
        {
            Show(new SearchViewModel(this, SearchText));
        }
    }

    public static void OnUi(Action action) => Application.Current.Dispatcher.Invoke(action);
}
