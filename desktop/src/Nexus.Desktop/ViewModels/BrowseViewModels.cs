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
