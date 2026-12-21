// path: ios/DosarCuSinaTests/ExampleTests.swift
@Test func waitsForThePermission() async {
    NotificationCenter.default.post(name: becameActive, object: nil)
    repeat {
        try? await Task.sleep(for: .milliseconds(5))
    } while permission.status != .denied
}
