using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;

namespace Nexus.Desktop.Views;

internal static class ViewHelpers
{
    /// <summary>
    /// A horizontal row inside a vertical page would swallow the mouse wheel. Shift+wheel scrolls the row; a plain
    /// wheel is handed to the page.
    /// </summary>
    public static void ForwardWheel(object sender, MouseWheelEventArgs e)
    {
        if (sender is not ScrollViewer row) return;
        if (Keyboard.Modifiers == ModifierKeys.Shift)
        {
            row.ScrollToHorizontalOffset(row.HorizontalOffset - e.Delta);
            e.Handled = true;
            return;
        }
        e.Handled = true;
        var parent = FindParent<ScrollViewer>(VisualTreeHelper.GetParent(row));
        parent?.RaiseEvent(new MouseWheelEventArgs(e.MouseDevice, e.Timestamp, e.Delta)
        {
            RoutedEvent = UIElement.MouseWheelEvent,
            Source = sender,
        });
    }

    public static T? FindParent<T>(DependencyObject? node) where T : DependencyObject
    {
        while (node is not null and not T)
        {
            node = VisualTreeHelper.GetParent(node);
        }
        return node as T;
    }
}
