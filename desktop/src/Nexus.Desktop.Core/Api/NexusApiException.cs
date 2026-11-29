namespace Nexus.Desktop.Core.Api;

/// <summary>An RFC 9457 problem returned by the server, with its stable machine-readable code.</summary>
public sealed class NexusApiException(int status, string code, string message) : Exception(message)
{
    public int Status { get; } = status;
    public string Code { get; } = code;
}
