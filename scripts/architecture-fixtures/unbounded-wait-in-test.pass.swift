// path: ios/DosarCuSinaTests/ExampleTests.swift
@Test func waitsForTheWork() async throws {
    let first = Task { await flow.export(password: nil) }
    try await waitUntil("the export to ask for Face ID") { flow.work != nil }
    for name in names { #expect(!name.isEmpty, "while it waits, it says so") }
    // while flow.work == nil { await Task.yield() }
    let key = keyring.syncedAccount(for: old)
    try await Task.sleep(for: .milliseconds(20))
    await first.value
}
