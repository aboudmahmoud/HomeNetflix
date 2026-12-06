using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Threading;
using LibVLCSharp.Shared;
using Nexus.Desktop.Core.Api;
using Nexus.Desktop.Core.Playback;
using Nexus.Desktop.ViewModels;

namespace Nexus.Desktop;

/// <summary>
/// Full-window player. The server is asked for a playback session with the desktop's device profile; libVLC
/// decodes nearly everything, so that is normally the original file (direct play) and audio/subtitle tracks are
/// switched inside the player. Position is reported every 10 s and on close, which drives resume and
/// "Continue Watching".
/// </summary>
public partial class PlayerWindow : Window
{
    private static readonly Lazy<LibVLC> Vlc = new(() => new LibVLC("--no-video-title-show"));
    private const int HeartbeatSeconds = 10;
    private const int NextEpisodeCountdown = 10;

    private readonly Shell _shell;
    private readonly MediaPlayer _player;
    private readonly DispatcherTimer _heartbeat = new() { Interval = TimeSpan.FromSeconds(HeartbeatSeconds) };
    private readonly DispatcherTimer _hideControls = new() { Interval = TimeSpan.FromSeconds(3) };
    private readonly DispatcherTimer _countdown = new() { Interval = TimeSpan.FromSeconds(1) };

    private long _itemId;
    private long? _startPositionMs;
    private long? _fileId;
    private SessionView? _session;
    private Media? _media;
    private long _positionMs;
    private long _durationMs;
    private bool _dragging;
    private bool _updatingSeek;
    private bool _closing;
    private bool _ended;
    private int _countdownLeft;
    private string? _menu;
    private static readonly float[] Speeds = [1f, 1.25f, 1.5f, 2f];
    private float _speed = 1f; // kept when the player moves on to the next episode
    private WindowState _restoreState;

    public PlayerWindow(Shell shell, long itemId, long? startPositionMs, long? fileId = null)
    {
        InitializeComponent();
        _shell = shell;
        _itemId = itemId;
        _startPositionMs = startPositionMs;
        _fileId = fileId;

        _player = new MediaPlayer(Vlc.Value) { EnableHardwareDecoding = true, EnableMouseInput = false, EnableKeyInput = false };
        _player.TimeChanged += (_, e) => Dispatcher.BeginInvoke(() => OnTime(e.Time));
        _player.LengthChanged += (_, e) => Dispatcher.BeginInvoke(() =>
        {
            if (_session?.DurationMs is null or 0 && e.Length > 0) _durationMs = Offset + e.Length;
        });
        _player.Playing += (_, _) => Dispatcher.BeginInvoke(OnPlaying);
        _player.Paused += (_, _) => Dispatcher.BeginInvoke(() => PlayPause.Content = "");
        _player.EndReached += (_, _) => Dispatcher.BeginInvoke(OnEnded);
        _player.EncounteredError += (_, _) => Dispatcher.BeginInvoke(() =>
            ShowError("This video could not be played. The file may be damaged or the server stopped sending it."));

        VolumeSlider.Value = Math.Clamp(shell.Settings.Volume, 0, 100);
        _heartbeat.Tick += async (_, _) => await HeartbeatAsync();
        _hideControls.Tick += (_, _) => SetControlsVisible(false);
        _countdown.Tick += (_, _) => CountdownTick();

        Video.Loaded += async (_, _) =>
        {
            Video.MediaPlayer = _player;
            await StartAsync();
        };
        Closing += OnClosing;
    }

    private long Offset => _session?.StreamOffsetMs ?? 0;
    private bool IsHls => string.Equals(_session?.Protocol, "HLS", StringComparison.OrdinalIgnoreCase);

    // ------------------------------------------------------------ session

    private async Task StartAsync()
    {
        ShowStatus("Starting…");
        try
        {
            var session = await _shell.Api.StartPlaybackAsync(
                new StartRequest(_itemId, _startPositionMs, DesktopProfile.Create(), _fileId));
            if (_closing)
            {
                await _shell.Api.StopPlaybackAsync(session.SessionId, session.StartPositionMs);
                return;
            }
            _session = session;
            _durationMs = session.DurationMs ?? 0;
            _positionMs = session.StartPositionMs;
            _ended = false;
            TitleText.Text = session.Title;
            SubtitleText.Text = session.Type == "EPISODE" && session.DisplayTitle != session.Title ? session.DisplayTitle : "";
            Title = session.DisplayTitle + " – Nexus";
            NextButton.Visibility = session.NextEpisode is null ? Visibility.Collapsed : Visibility.Visible;
            Load(session, session.StartPositionMs);
            _heartbeat.Start();
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            ShowError(PageViewModel.Describe(e));
        }
    }

    private void Load(SessionView session, long positionMs)
    {
        var old = _media;
        _media = new Media(Vlc.Value, _shell.Api.Absolute(session.StreamUrl));
        var startInStream = Math.Max(0, positionMs - session.StreamOffsetMs);
        if (startInStream > 0)
        {
            _media.AddOption(":start-time=" + (startInStream / 1000.0).ToString("0.###", System.Globalization.CultureInfo.InvariantCulture));
        }
        // Subtitle files next to the video (.srt/.ass) are not inside the stream; the server converts them to WebVTT.
        foreach (var sub in session.Subtitles.Where(s => s.External && s.Supported && s.Url is not null))
        {
            _media.AddSlave(MediaSlaveType.Subtitle, 4, _shell.Api.Absolute(sub.Url!).ToString());
        }
        _player.Play(_media);
        old?.Dispose();
    }

    private void OnPlaying()
    {
        PlayPause.Content = "";
        StatusPanel.Visibility = Visibility.Collapsed;
        _player.Volume = (int)VolumeSlider.Value;
        _player.SetRate(_speed); // a new stream starts at normal speed
        ArmHide();
    }

    private void OnTime(long streamTimeMs)
    {
        if (_session is null) return;
        _positionMs = Offset + streamTimeMs;
        UpdateTimeline();
        var next = _session.NextEpisode;
        if (next is not null && _durationMs > 0 && NextPanel.Visibility != Visibility.Visible && !_countdown.IsEnabled
            && _positionMs > _durationMs - Math.Min(30_000, _durationMs / 10))
        {
            NextTitle.Text = Episode(next.SeasonNumber, next.EpisodeNumber, next.Title);
            NextLabel.Text = "Next episode";
            NextPanel.Visibility = Visibility.Visible;
        }
    }

    private void OnEnded()
    {
        _ended = true;
        if (_durationMs > 0) _positionMs = _durationMs;
        if (_session?.NextEpisode is not null)
        {
            _countdownLeft = NextEpisodeCountdown;
            NextPanel.Visibility = Visibility.Visible;
            CountdownTick();
            _countdown.Start();
        }
        else
        {
            Close();
        }
    }

    private void CountdownTick()
    {
        if (_countdownLeft <= 0)
        {
            _countdown.Stop();
            PlayNext();
            return;
        }
        NextLabel.Text = $"Next episode in {_countdownLeft}";
        _countdownLeft--;
    }

    private async void PlayNext()
    {
        var next = _session?.NextEpisode;
        if (next is null) return;
        _countdown.Stop();
        NextPanel.Visibility = Visibility.Collapsed;
        await StopSessionAsync();
        _itemId = next.Id;
        _fileId = null;
        _startPositionMs = null; // resume point of the next episode, if any
        await StartAsync();
    }

    private async Task HeartbeatAsync()
    {
        if (_session is null) return;
        try
        {
            await _shell.Api.HeartbeatAsync(_session.SessionId, _positionMs, paused: !_player.IsPlaying);
        }
        catch (NexusApiException e) when (e.Status == 404)
        {
            // The server forgot the session (restart or long pause): start again where we are.
            _heartbeat.Stop();
            _startPositionMs = _positionMs;
            _session = null;
            await StartAsync();
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException)
        {
            // transient network problem; the next heartbeat tries again
        }
    }

    private async Task StopSessionAsync()
    {
        _heartbeat.Stop();
        var session = _session;
        _session = null;
        var position = _positionMs;
        await Task.Run(() => _player.Stop()); // never stop libVLC on the UI thread: it can deadlock with its events
        if (session is null) return;
        try
        {
            await _shell.Api.StopPlaybackAsync(session.SessionId, position);
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            // the server reaps idle sessions itself; progress up to the last heartbeat is kept
        }
    }

    private async void OnClosing(object? sender, System.ComponentModel.CancelEventArgs e)
    {
        if (_closing) return;
        e.Cancel = true;
        _closing = true;
        _countdown.Stop();
        _hideControls.Stop();
        Mouse.OverrideCursor = null;
        _shell.Settings.Volume = (int)VolumeSlider.Value;
        _shell.Settings.Save();
        await StopSessionAsync();
        Video.MediaPlayer = null;
        _player.Dispose();
        _media?.Dispose();
        Closing -= OnClosing;
        Close();
    }

    // ------------------------------------------------------------ seeking

    private void SeekTo(long positionMs)
    {
        if (_session is null) return;
        positionMs = Math.Clamp(positionMs, 0, _durationMs > 0 ? _durationMs - 1000 : long.MaxValue);
        NextPanel.Visibility = Visibility.Collapsed;
        _countdown.Stop();
        if (_ended)
        {
            // libVLC cannot seek after the end; reopen the stream at the target.
            _ended = false;
            Load(_session, positionMs);
        }
        else if (!IsHls || positionMs >= Offset)
        {
            _player.Time = positionMs - Offset;
        }
        else
        {
            // A converted (HLS) stream only covers from its start offset; earlier positions need a new stream.
            Load(_session, positionMs);
        }
        _positionMs = positionMs;
        UpdateTimeline();
    }

    private void UpdateTimeline()
    {
        ElapsedText.Text = PlaybackFormat.Time(_positionMs);
        RemainingText.Text = _durationMs > 0 ? "-" + PlaybackFormat.Time(_durationMs - _positionMs) : "";
        if (!_dragging && _durationMs > 0)
        {
            _updatingSeek = true;
            Seek.Value = (double)_positionMs / _durationMs;
            _updatingSeek = false;
        }
    }

    private void Seek_DragStarted(object sender, RoutedEventArgs e) => _dragging = true;

    private void Seek_DragCompleted(object sender, RoutedEventArgs e)
    {
        _dragging = false;
        SeekTo((long)(Seek.Value * _durationMs));
    }

    private void Seek_PreviewMouseLeftButtonUp(object sender, MouseButtonEventArgs e)
    {
        if (!_dragging) SeekTo((long)(Seek.Value * _durationMs));
    }

    private void Seek_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (_updatingSeek || _durationMs <= 0) return;
        ElapsedText.Text = PlaybackFormat.Time((long)(e.NewValue * _durationMs));
    }

    // ------------------------------------------------------------ controls

    private void TogglePlay()
    {
        if (_session is null) return;
        if (_ended) SeekTo(0);
        else if (_player.IsPlaying) _player.Pause();
        else _player.Play();
        ArmHide();
    }

    private void PlayPause_Click(object sender, RoutedEventArgs e) => TogglePlay();
    private void Back10_Click(object sender, RoutedEventArgs e) => SeekTo(_positionMs - 10_000);
    private void Forward10_Click(object sender, RoutedEventArgs e) => SeekTo(_positionMs + 10_000);
    private void PlayNext_Click(object sender, RoutedEventArgs e) => PlayNext();
    private void Close_Click(object sender, RoutedEventArgs e) => Close();

    private void CancelNext_Click(object sender, RoutedEventArgs e)
    {
        _countdown.Stop();
        NextPanel.Visibility = Visibility.Collapsed;
        if (_ended) Close();
    }

    private void Mute_Click(object sender, RoutedEventArgs e)
    {
        _player.Mute = !_player.Mute;
        MuteButton.Content = _player.Mute ? "" : "";
    }

    private void Volume_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (_player is null) return;
        _player.Volume = (int)e.NewValue;
        if (_player.Mute && e.NewValue > 0)
        {
            _player.Mute = false;
            MuteButton.Content = "";
        }
    }

    private void Fullscreen_Click(object sender, RoutedEventArgs e) => ToggleFullscreen();

    private void ToggleFullscreen()
    {
        if (WindowStyle == WindowStyle.None)
        {
            WindowStyle = WindowStyle.SingleBorderWindow;
            ResizeMode = ResizeMode.CanResize;
            WindowState = _restoreState;
            FullscreenButton.Content = "";
        }
        else
        {
            _restoreState = WindowState;
            WindowState = WindowState.Normal; // re-maximize so the borderless window covers the taskbar
            WindowStyle = WindowStyle.None;
            ResizeMode = ResizeMode.NoResize;
            WindowState = WindowState.Maximized;
            FullscreenButton.Content = "";
        }
    }

    // ------------------------------------------------------------ track menu (audio / subtitles / info)

    private void Subtitles_Click(object sender, RoutedEventArgs e) => ToggleMenu("tracks");
    private void Info_Click(object sender, RoutedEventArgs e) => ToggleMenu("info");
    private void Speed_Click(object sender, RoutedEventArgs e) => ToggleMenu("speed");

    private void SetSpeed(float speed)
    {
        _speed = speed;
        _player.SetRate(speed);
        SpeedButton.Content = SpeedLabel(speed);
    }

    private static string SpeedLabel(float speed) =>
        speed.ToString("0.##", System.Globalization.CultureInfo.InvariantCulture) + "x";

    private void StepSpeed(int direction)
    {
        var index = Math.Clamp(Array.IndexOf(Speeds, _speed) + direction, 0, Speeds.Length - 1);
        SetSpeed(Speeds[index]);
    }

    private void ToggleMenu(string menu)
    {
        if (MenuPanel.Visibility == Visibility.Visible && _menu == menu)
        {
            MenuPanel.Visibility = Visibility.Collapsed;
            return;
        }
        _menu = menu;
        MenuItems.Children.Clear();
        if (menu == "tracks") BuildTrackMenu();
        else if (menu == "speed") BuildSpeedMenu();
        else BuildInfo();
        MenuPanel.Visibility = Visibility.Visible;
        _hideControls.Stop();
    }

    private void BuildTrackMenu()
    {
        Header("Audio");
        var audio = _player.AudioTrackDescription.Where(t => t.Id >= 0).ToList();
        if (audio.Count == 0) Note("No audio");
        foreach (var track in audio)
        {
            var id = track.Id;
            Item(track.Name ?? $"Track {id}", _player.AudioTrack == id, () => _player.SetAudioTrack(id));
        }
        Header("Subtitles");
        Item("Off", _player.Spu < 0, () => _player.SetSpu(-1));
        foreach (var track in _player.SpuDescription.Where(t => t.Id >= 0))
        {
            var id = track.Id;
            Item(track.Name ?? $"Track {id}", _player.Spu == id, () => _player.SetSpu(id));
        }
        var added = _session?.Subtitles.Where(s => s.Added).ToList() ?? [];
        if (added.Count > 0)
        {
            Header("Added subtitles");
            foreach (var sub in added)
            {
                var s = sub;
                Item("✕  Remove " + (s.Title ?? "subtitles"), false, () => _ = RemoveSubtitlesAsync(s));
            }
        }
        Item("+  Add subtitles…", false, OpenAddSubtitles);
    }

    private void OpenAddSubtitles()
    {
        if (_session is null) return;
        var dialog = new AddSubtitlesWindow(_shell.Api, _session.SessionId) { Owner = this };
        if (dialog.ShowDialog() != true || dialog.Result is null) return;
        var before = _session.Subtitles.Select(s => s.Id).ToHashSet();
        _session = _session with { Subtitles = dialog.Result };
        // Show the new subtitles right away (the server converts them to WebVTT for this player).
        foreach (var sub in dialog.Result.Where(s => !before.Contains(s.Id) && s.Url is not null))
        {
            _player.AddSlave(MediaSlaveType.Subtitle, _shell.Api.Absolute(sub.Url!).ToString(), sub.Id == dialog.AddedId);
        }
    }

    private async Task RemoveSubtitlesAsync(SubtitleOption sub)
    {
        if (_session is null) return;
        try
        {
            var list = await _shell.Api.RemoveSubtitleAsync(_session.SessionId, sub.Id);
            _session = _session with { Subtitles = list };
            // libVLC can't drop a track from the playing video: hide subtitles; it is gone the next time this opens.
            _player.SetSpu(-1);
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            MessageBox.Show(this, PageViewModel.Describe(e), "Nexus", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
    }

    private void BuildSpeedMenu()
    {
        Header("Playback speed");
        foreach (var speed in Speeds)
        {
            var s = speed;
            Item(s == 1f ? "1x (Normal)" : SpeedLabel(s), _speed == s, () => SetSpeed(s));
        }
    }

    private void BuildInfo()
    {
        var s = _session;
        if (s is null) return;
        Header("Playback");
        Note(s.Method switch
        {
            "DIRECT_PLAY" => "Direct play: original file",
            "DIRECT_STREAM" => "Direct stream: repackaged, not converted",
            _ => "Converting on the server",
        });
        if (s.Reasons.Count > 0) Note(string.Join(", ", s.Reasons));
        if (s.Video is { } v)
        {
            Note($"Video: {v.Codec?.ToUpperInvariant()} {v.Width}×{v.Height}" + (v.Transcoded ? $" → {v.OutputHeight}p" : ""));
        }
    }

    private void Header(string text) => MenuItems.Children.Add(new TextBlock
    {
        Text = text.ToUpperInvariant(), FontSize = 11, FontWeight = FontWeights.SemiBold, Margin = new Thickness(14, 10, 14, 4),
        Foreground = (System.Windows.Media.Brush)FindResource("Muted"),
    });

    private void Note(string text) => MenuItems.Children.Add(new TextBlock
    {
        Text = text, FontSize = 13, Margin = new Thickness(14, 4, 14, 4), TextWrapping = TextWrapping.Wrap, MaxWidth = 360,
    });

    private void Item(string text, bool selected, Action select)
    {
        var button = new Button
        {
            Style = (Style)FindResource("MenuItemButton"),
            Content = new TextBlock
            {
                Text = (selected ? "✓  " : "     ") + text,
                FontWeight = selected ? FontWeights.SemiBold : FontWeights.Normal,
            },
        };
        button.Click += (_, _) =>
        {
            select();
            MenuPanel.Visibility = Visibility.Collapsed;
            ArmHide();
        };
        MenuItems.Children.Add(button);
    }

    // ------------------------------------------------------------ overlay visibility & input

    private void Overlay_MouseMove(object sender, MouseEventArgs e)
    {
        SetControlsVisible(true);
        ArmHide();
    }

    private void Overlay_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (!ReferenceEquals(e.OriginalSource, Overlay)) return;
        if (MenuPanel.Visibility == Visibility.Visible)
        {
            MenuPanel.Visibility = Visibility.Collapsed;
            return;
        }
        if (e.ClickCount == 2) ToggleFullscreen();
        else TogglePlay();
    }

    private void ArmHide()
    {
        _hideControls.Stop();
        if (_player.IsPlaying && MenuPanel.Visibility != Visibility.Visible) _hideControls.Start();
    }

    private void SetControlsVisible(bool visible)
    {
        if (!visible && (!_player.IsPlaying || MenuPanel.Visibility == Visibility.Visible || Seek.IsMouseOver || _dragging))
        {
            return;
        }
        _hideControls.Stop();
        var v = visible ? Visibility.Visible : Visibility.Hidden;
        TopBar.Visibility = v;
        BottomBar.Visibility = v;
        Overlay.Cursor = visible ? null : Cursors.None;
    }

    protected override void OnPreviewKeyDown(KeyEventArgs e)
    {
        base.OnPreviewKeyDown(e);
        SetControlsVisible(true);
        ArmHide();
        switch (e.Key)
        {
            case Key.Space or Key.K or Key.MediaPlayPause:
                TogglePlay();
                break;
            case Key.Left or Key.J:
                SeekTo(_positionMs - 10_000);
                break;
            case Key.Right or Key.L:
                SeekTo(_positionMs + 10_000);
                break;
            case Key.Up:
                VolumeSlider.Value = Math.Min(100, VolumeSlider.Value + 5);
                break;
            case Key.Down:
                VolumeSlider.Value = Math.Max(0, VolumeSlider.Value - 5);
                break;
            case Key.M:
                Mute_Click(this, e);
                break;
            case Key.F or Key.F11:
                ToggleFullscreen();
                break;
            case Key.N:
                PlayNext();
                break;
            case Key.OemPeriod when Keyboard.Modifiers == ModifierKeys.Shift: // ">"
                StepSpeed(+1);
                break;
            case Key.OemComma when Keyboard.Modifiers == ModifierKeys.Shift: // "<"
                StepSpeed(-1);
                break;
            case Key.Escape:
                if (MenuPanel.Visibility == Visibility.Visible) MenuPanel.Visibility = Visibility.Collapsed;
                else if (WindowStyle == WindowStyle.None) ToggleFullscreen();
                else Close();
                break;
            default:
                return;
        }
        e.Handled = true;
    }

    // ------------------------------------------------------------ helpers

    private void ShowStatus(string text)
    {
        StatusText.Text = text;
        StatusClose.Visibility = Visibility.Collapsed;
        StatusPanel.Visibility = Visibility.Visible;
    }

    private void ShowError(string text)
    {
        _heartbeat.Stop();
        StatusText.Text = text;
        StatusClose.Visibility = Visibility.Visible;
        StatusPanel.Visibility = Visibility.Visible;
        SetControlsVisible(true);
    }

    private static string Episode(int? season, int? episode, string title) =>
        PlaybackFormat.EpisodeCode(season, episode) is { } code ? $"{code} · {title}" : title;
}
