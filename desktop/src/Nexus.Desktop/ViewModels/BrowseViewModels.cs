using System.Collections.ObjectModel;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Nexus.Desktop.Core.Api;

namespace Nexus.Desktop.ViewModels;

public sealed record RowViewModel(string Id, string Title, IReadOnlyList<CardViewModel> Items, string? NavKey);

public sealed partial class HomeViewModel(Shell shell) : PageViewModel(shell)
{
    private static readonly Dictionary<string, string> RowTargets = new()
    {
        ["movies"] = "movies", ["shows"] = "shows", ["anime"] = "anime",
    };

    public override string? NavKey => "home";

    public ObservableCollection<RowViewModel> Rows { get; } = [];

    [ObservableProperty] private CardViewModel? _hero;
    [ObservableProperty] private bool _isEmpty;

    protected override async Task LoadAsync()
    {
        var rows = await Api.HomeAsync();
        Rows.Clear();
        foreach (var row in rows.Where(r => r.Items.Count > 0))
        {
            Rows.Add(new RowViewModel(row.Id, row.Title, row.Items.Select(i => new CardViewModel(i, Shell)).ToList(),
                RowTargets.GetValueOrDefault(row.Id)));
        }
        // Hero: the most recently added title, like the web app.
        Hero = Rows.FirstOrDefault(r => r.Id == "recently-added")?.Items.FirstOrDefault()
               ?? Rows.FirstOrDefault()?.Items.FirstOrDefault();
        IsEmpty = Rows.Count == 0;
    }

    [RelayCommand]
    private void SeeAll(string? navKey)
    {
        if (navKey is not null) Shell.Navigate(navKey);
    }

    [RelayCommand]
    private void AddFolders() => Shell.Navigate("libraries");

    [RelayCommand]
    private void PlayHero()
    {
        if (Hero is not null) Shell.Play(Hero.Card.Id, null);
    }

    [RelayCommand]
    private void HeroDetails()
    {
        if (Hero is not null) Shell.OpenTitle(Hero.Card.Id);
    }
}

/// <summary>Movies / TV Shows / Anime grid with sorting and infinite scrolling.</summary>
public sealed partial class BrowseViewModel(Shell shell, string navKey, string title, string? type, string? category)
    : PageViewModel(shell)
{
    private string? _cursor;
    private bool _loadingMore;

    public override string? NavKey => navKey;
    public string Title { get; } = title;
    public ObservableCollection<CardViewModel> Items { get; } = [];

    public IReadOnlyList<KeyValuePair<string, string>> SortOptions { get; } =
    [
        new("title", "A–Z"), new("-addedAt", "Recently added"), new("-year", "Newest"),
    ];

    [ObservableProperty] private string _sort = "title";
    [ObservableProperty] private int _total;
    [ObservableProperty] private bool _isEmpty;

    partial void OnSortChanged(string value) => _ = RefreshAsync();

    protected override async Task LoadAsync()
    {
        _cursor = null;
        var page = await Api.BrowseAsync(type, category, Sort, null);
        Items.Clear();
        Append(page);
    }

    /// <summary>Called by the view when the user scrolls near the end of the grid.</summary>
    public async Task LoadMoreAsync()
    {
        if (_cursor is null || _loadingMore) return;
        _loadingMore = true;
        try
        {
            Append(await Api.BrowseAsync(type, category, Sort, _cursor));
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            Error = Describe(e);
        }
        finally
        {
            _loadingMore = false;
        }
    }

    private void Append(Page page)
    {
        foreach (var item in page.Items) Items.Add(new CardViewModel(item, Shell));
        _cursor = page.NextCursor;
        Total = page.Total;
        IsEmpty = Items.Count == 0;
    }
}

public sealed partial class SearchViewModel(Shell shell, string query) : PageViewModel(shell)
{
    public ObservableCollection<CardViewModel> Results { get; } = [];

    [ObservableProperty] private string _query = query;
    [ObservableProperty] private bool _isEmpty;

    protected override async Task LoadAsync()
    {
        var q = Query.Trim();
        Results.Clear();
        if (q.Length == 0)
        {
            IsEmpty = false;
            return;
        }
        foreach (var item in await Api.SearchAsync(q)) Results.Add(new CardViewModel(item, Shell));
        IsEmpty = Results.Count == 0;
    }
}
