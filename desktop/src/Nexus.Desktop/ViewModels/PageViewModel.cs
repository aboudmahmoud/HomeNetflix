using CommunityToolkit.Mvvm.ComponentModel;
using Nexus.Desktop.Core.Api;

namespace Nexus.Desktop.ViewModels;

/// <summary>A screen in the main window. Loads its data when shown and again when returned to.</summary>
public abstract partial class PageViewModel(Shell shell) : ObservableObject
{
    protected Shell Shell { get; } = shell;
    protected NexusClient Api => Shell.Api;

    [ObservableProperty] private bool _isLoading;
    [ObservableProperty] private string? _error;

    /// <summary>Which top-bar tab is highlighted while this page is shown ("home", "movies"...), if any.</summary>
    public virtual string? NavKey => null;

    public async Task RefreshAsync()
    {
        IsLoading = true;
        Error = null;
        try
        {
            await LoadAsync();
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            Error = Describe(e);
        }
        finally
        {
            IsLoading = false;
        }
    }

    protected abstract Task LoadAsync();

    [CommunityToolkit.Mvvm.Input.RelayCommand]
    private Task RetryAsync() => RefreshAsync();

    public static string Describe(Exception e) => e switch
    {
        NexusApiException api => api.Message,
        HttpRequestException => "Cannot reach the Nexus server. Is it running?",
        TaskCanceledException => "The server took too long to answer.",
        _ => e.Message,
    };
}
