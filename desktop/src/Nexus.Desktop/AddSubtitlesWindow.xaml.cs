using System.Windows;
using System.Windows.Input;
using System.Windows.Threading;
using Microsoft.Win32;
using Nexus.Desktop.Core.Api;
using Nexus.Desktop.ViewModels;

namespace Nexus.Desktop;

/// <summary>
/// Add subtitles to the video that is playing: a subtitle file found in the library folders (nearby ones are listed
/// at once; typing searches the whole library folder), or a file from this PC. On the server PC "this PC" is the
/// server itself, so any subtitle file on it can be added. Double-click (or Enter) adds a listed file.
/// </summary>
public partial class AddSubtitlesWindow : Window
{
    private sealed record Row(SubtitleCandidate Candidate)
    {
        public string Name => Candidate.Name;
        public string Where => (Candidate.Nearby ? "Same folder as the video"
                                   : string.IsNullOrEmpty(Candidate.Folder) ? "Top of the library folder" : Candidate.Folder.Replace("/", " › "))
                               + (Candidate.Language is { } l ? " · " + l : "");
    }

    private static readonly KeyValuePair<string, string>[] Languages =
    [
        new("", "Detect from the file name"), new("ara", "العربية (Arabic)"), new("eng", "English"),
        new("fra", "Français (French)"), new("spa", "Español (Spanish)"), new("deu", "Deutsch (German)"),
        new("tur", "Türkçe (Turkish)"), new("jpn", "日本語 (Japanese)"),
    ];

    private readonly NexusClient _api;
    private readonly string _sessionId;
    private readonly DispatcherTimer _debounce = new() { Interval = TimeSpan.FromMilliseconds(300) };
    private int _searchVersion;

    /// <summary>The session's subtitle list after the change, and the id of the subtitles just added.</summary>
    public IReadOnlyList<SubtitleOption>? Result { get; private set; }
    public long? AddedId { get; private set; }

    public AddSubtitlesWindow(NexusClient api, string sessionId)
    {
        InitializeComponent();
        _api = api;
        _sessionId = sessionId;
        LanguageBox.ItemsSource = Languages;
        _debounce.Tick += async (_, _) =>
        {
            _debounce.Stop();
            await SearchAsync();
        };
        Loaded += async (_, _) => await SearchAsync();
    }

    private void Search_TextChanged(object sender, System.Windows.Controls.TextChangedEventArgs e)
    {
        _debounce.Stop();
        _debounce.Start();
    }

    private async Task SearchAsync()
    {
        var version = ++_searchVersion;
        var query = SearchBox.Text.Trim();
        ListTitle.Text = query.Length == 0 ? "Subtitle files near this video" : "Found in your library";
        EmptyText.Text = "Looking…";
        EmptyText.Visibility = Visibility.Visible;
        Candidates.ItemsSource = null;
        try
        {
            var found = await _api.SubtitleCandidatesAsync(_sessionId, query.Length == 0 ? null : query);
            if (version != _searchVersion) return;
            Candidates.ItemsSource = found.Select(c => new Row(c)).ToList();
            EmptyText.Text = found.Count > 0 ? ""
                : query.Length == 0 ? "No subtitle files near this video. Search, or choose a file from this PC."
                : "No subtitle files match that search.";
            EmptyText.Visibility = found.Count > 0 ? Visibility.Collapsed : Visibility.Visible;
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            if (version == _searchVersion) ShowError(PageViewModel.Describe(e));
        }
    }

    private string? ChosenLanguage => LanguageBox.SelectedValue as string is { Length: > 0 } l ? l : null;

    private async void Candidates_MouseDoubleClick(object sender, MouseButtonEventArgs e) => await AttachSelectedAsync();

    private async void Candidates_KeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key == Key.Enter) await AttachSelectedAsync();
    }

    private async Task AttachSelectedAsync()
    {
        if (Candidates.SelectedItem is not Row row) return;
        await ChangeAsync(() => _api.AttachSubtitleAsync(_sessionId, row.Candidate.Path, ChosenLanguage));
    }

    private async void Upload_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFileDialog
        {
            Title = "Choose a subtitle file",
            Filter = "Subtitle files (*.srt;*.ass;*.ssa;*.vtt)|*.srt;*.ass;*.ssa;*.vtt",
        };
        if (dialog.ShowDialog(this) != true) return;
        await ChangeAsync(() => _api.UploadSubtitleAsync(_sessionId, dialog.FileName, ChosenLanguage));
    }

    private async Task ChangeAsync(Func<Task<List<SubtitleOption>>> change)
    {
        ErrorText.Visibility = Visibility.Collapsed;
        IsEnabled = false;
        Cursor = Cursors.Wait;
        try
        {
            var before = (await _api.SubtitlesAsync(_sessionId)).Select(s => s.Id).ToHashSet();
            var after = await change();
            Result = after;
            AddedId = after.Where(s => s.Added && !before.Contains(s.Id)).Select(s => (long?)s.Id).Min();
            DialogResult = true;
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException or System.IO.IOException)
        {
            ShowError(e is System.IO.IOException ? "That file could not be read: " + e.Message : PageViewModel.Describe(e));
        }
        finally
        {
            IsEnabled = true;
            Cursor = null;
        }
    }

    private void ShowError(string message)
    {
        ErrorText.Text = message;
        ErrorText.Visibility = Visibility.Visible;
        EmptyText.Visibility = Visibility.Collapsed;
    }
}
