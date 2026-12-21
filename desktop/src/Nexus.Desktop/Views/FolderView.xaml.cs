using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;

namespace Nexus.Desktop.Views;

public partial class FolderView : UserControl
{
    public FolderView() => InitializeComponent();

    /// <summary>The "⋯" button opens the same "Move to" menu as a right-click, under the button.</summary>
    private void More_Click(object sender, RoutedEventArgs e)
    {
        if (sender is not Button { ContextMenu: { } menu } button) return;
        menu.PlacementTarget = button;
        menu.Placement = PlacementMode.Bottom;
        menu.IsOpen = true;
    }
}
