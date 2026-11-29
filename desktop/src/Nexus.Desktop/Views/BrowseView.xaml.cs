using System.Windows.Controls;
using Nexus.Desktop.ViewModels;

namespace Nexus.Desktop.Views;

public partial class BrowseView : UserControl
{
    public BrowseView() => InitializeComponent();

    /// <summary>Infinite scroll: fetch the next page when the user is within one screen of the bottom.</summary>
    private void OnScrollChanged(object sender, ScrollChangedEventArgs e)
    {
        if (DataContext is BrowseViewModel vm && Scroller.ScrollableHeight - Scroller.VerticalOffset < Scroller.ViewportHeight)
        {
            _ = vm.LoadMoreAsync();
        }
    }
}
