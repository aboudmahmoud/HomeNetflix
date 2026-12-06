namespace Nexus.Desktop.Core.Library;

/// <summary>Plain-language reason for a scan problem, and what to do about it (same wording as the web app).</summary>
public static class ScanIssueText
{
    public static (string Reason, string Hint) Explain(string message)
    {
        var m = message.ToLowerInvariant();
        if (m.Contains("ffprobe could not read") || m.Contains("invalid data") || m.Contains("ebml header"))
            return ("The file is damaged or didn't finish downloading", "Download it again, then click Scan now.");
        if (m.Contains("not readable") || m.Contains("access is denied") || m.Contains("cannot read file"))
            return ("Windows didn't let Nexus open the file", "Check the file isn't open in another program and that it isn't blocked.");
        if (m.Contains("ffprobe") && m.Contains("not found"))
            return ("FFmpeg is missing on the server", "Install FFmpeg, restart the server, then click Scan now.");
        if (m.Contains("timed out") || m.Contains("timeout"))
            return ("Reading the file took too long", "The drive may be slow or asleep. Click Scan now to try again.");
        return ("The file could not be analysed", "Click Scan now to try again. If it keeps failing, the file may be damaged.");
    }
}
