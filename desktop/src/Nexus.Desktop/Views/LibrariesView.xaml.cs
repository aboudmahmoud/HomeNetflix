using System.Windows;
using System.Windows.Controls;
using Nexus.Desktop.ViewModels;

namespace Nexus.Desktop.Views;

public partial class LibrariesView : UserControl
{
    public LibrariesView() => InitializeComponent();

    private void OnTypeChecked(object sender, RoutedEventArgs e)
    {
        if (sender is RadioButton { Tag: string type } && DataContext is LibrariesViewModel vm)
        {
            vm.NewType = type;
        }
    }
}
