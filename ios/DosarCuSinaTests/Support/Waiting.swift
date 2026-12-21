import Testing

/// The one way a test waits for something another task does: it looks, gives way, pauses
/// a moment and looks again, and once `limit` has passed it fails the test there, saying
/// what it waited for. A wait of a test's own (`while x == nil { await Task.yield() }`)
/// never ends when what it waits for never comes, and holds the whole run until the job's
/// limit stops it with nothing to say (the `unbounded-wait-in-test` check).
///
/// It runs on the caller's actor, so the condition reads what the test reads, as the test
/// reads it.
func waitUntil(
    _ what: String,
    within limit: Duration = .seconds(10),
    isolation: isolated (any Actor)? = #isolation,
    sourceLocation: SourceLocation = #_sourceLocation,
    _ condition: () async -> Bool
) async throws {
    let clock = ContinuousClock()
    let deadline = clock.now.advanced(by: limit)
    while clock.now < deadline {
        if await condition() { return }
        await Task.yield()
        // A moment, so a look doesn't take the thread from what it waits for.
        try await Task.sleep(for: .milliseconds(1))
    }
    let held = await condition()
    try #require(held, "Waited \(limit) for \(what)", sourceLocation: sourceLocation)
}
