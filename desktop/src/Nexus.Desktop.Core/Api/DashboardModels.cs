namespace Nexus.Desktop.Core.Api;

public sealed record ServerStatus(
    string ServerId, string ServerName, string Version, DateTimeOffset StartedAt, long UptimeSeconds, int Port,
    IReadOnlyList<string> Addresses, string DataDir);

public sealed record MachineStatus(
    double? CpuPercent, double? ServerCpuPercent, long? MemoryTotalBytes, long? MemoryUsedBytes,
    long ServerMemoryUsedBytes, long ServerMemoryMaxBytes, int Processors);

public sealed record DiskStatus(string Path, long TotalBytes, long FreeBytes);

public sealed record ActiveStream(
    string SessionId, string Title, string Type, string Method, bool Transcoding, bool Paused, long PositionMs,
    long? DurationMs, string Client, DateTimeOffset StartedAt, DateTimeOffset LastActivity);

public sealed record DashboardResponse(
    ServerStatus Server, MachineStatus Machine, IReadOnlyList<DiskStatus> Disks, IReadOnlyList<ActiveStream> Streams,
    int Transcodes);
