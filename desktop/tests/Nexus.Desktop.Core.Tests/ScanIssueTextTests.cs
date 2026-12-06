using Nexus.Desktop.Core.Library;
using Xunit;

namespace Nexus.Desktop.Core.Tests;

public class ScanIssueTextTests
{
    [Theory]
    [InlineData("Could not analyse file: ffprobe could not read the file (exit code 1)", "damaged")]
    [InlineData("Not readable: Access is denied", "Windows didn't let")]
    [InlineData("Could not analyse file: timed out after 60 s", "too long")]
    [InlineData("Could not analyse file: something new", "could not be analysed")]
    public void ProblemsAreExplainedInPlainWords(string message, string expected)
    {
        var (reason, hint) = ScanIssueText.Explain(message);
        Assert.Contains(expected, reason);
        Assert.False(string.IsNullOrWhiteSpace(hint));
    }
}
