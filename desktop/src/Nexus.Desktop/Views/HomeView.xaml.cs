using System.Windows.Controls;
using System.Windows.Input;

namespace Nexus.Desktop.Views;

public partial class HomeView : UserControl
{
    public HomeView() => InitializeComponent();

    /// <summary>Rows scroll sideways with Shift+wheel; a plain wheel keeps scrolling the page.</summary>
    private void Row_PreviewMouseWheel(object sender, MouseWheelEventArgs e) => ViewHelpers.ForwardWheel(sender, e);
}
