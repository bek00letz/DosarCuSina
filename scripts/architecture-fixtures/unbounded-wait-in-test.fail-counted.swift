// path: ios/DosarCuSinaScreenshots/ExampleScreenshots.swift
@Test func waitsSomeTurns() async {
    for _ in 0..<100 where sharing.running == nil { await Task.yield() }
}
