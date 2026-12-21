// path: ios/DosarCuSinaTests/ExampleTests.swift
@Test func waitsForTheWork() async {
    let first = Task { await flow.export(password: nil) }
    while flow.work == nil { await Task.yield() }
    await first.value
}
