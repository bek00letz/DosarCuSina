import Foundation
import Testing
@testable import DosarCuSina

/// The app's locks are the phone's own lock, never a second one: on a phone with no passcode
/// there is nothing to unlock with, so nothing asks and every lock is open. The person's lock
/// choices stay, and apply again as soon as a passcode is set.
@MainActor
@Suite("Locks on a phone with no passcode")
struct NoPhoneLockTests {
    private func vault(_ authenticator: FakeAuthenticator, appLock: Bool = true) -> BiometricVaultManager {
        BiometricVaultManager(authenticator: authenticator, appLockEnabled: { appLock }, observesAppLifecycle: false)
    }

    @Test func withNoPasscodeNothingIsLockedAndNothingAsks() async {
        let authenticator = FakeAuthenticator(.fail)
        authenticator.hasPhoneLock = false
        let vault = vault(authenticator)

        #expect(!vault.phoneHasLock)
        #expect(vault.isSessionUnlocked)
        #expect(!vault.isAppLocked, "The app lock has nothing to lock with")
        #expect(!vault.isLocked(sectionIsSensitive: true), "A locked category's sections open")

        #expect(await vault.unlock(reason: "Acte") == .success)
        #expect(await vault.authenticateForReveal(reason: "Arată PIN") == .success)
        #expect(await vault.confirmSharing(fromLockedCategory: true, reason: "Trimite") == .success)
        #expect(await vault.confirmWholeBinder(anySectionLocked: true, reason: "Backup") == .success)
        #expect(await vault.confirmClosing(inLockedCategory: true, reason: "Am rezolvat") == .success)
        #expect(await vault.confirmLowering(reason: "Oprește") != nil)
        #expect(authenticator.prompts == 0, "Nothing is ever asked")

        vault.lock()
        #expect(vault.isSessionUnlocked, "Closing the session leaves nothing locked either")
    }

    @Test func withNoPasscodeNothingCoversTheApp() {
        for phase in [LockCover.Phase.active, .inactive, .background] {
            #expect(LockCover.decide(appLockEnabled: true, anySectionLocked: true, isSessionUnlocked: true,
                                     phase: phase, isAuthenticating: false, phoneHasLock: false) == nil)
        }
        #expect(LockCover.decide(appLockEnabled: true, anySectionLocked: true, isSessionUnlocked: true,
                                 phase: .background, isAuthenticating: false) == .privacy,
                "With a passcode the app-switcher cover stays")
    }

    @Test func withAPasscodeTheLocksAskAsBefore() async {
        let authenticator = FakeAuthenticator(.fail)
        let vault = vault(authenticator)

        #expect(vault.phoneHasLock)
        #expect(vault.isAppLocked)
        #expect(vault.isLocked(sectionIsSensitive: true))
        #expect(await vault.unlock(reason: "Acte") == .failed)
        #expect(await vault.confirmSharing(fromLockedCategory: true, reason: "Trimite") == .failed)
        #expect(await vault.confirmLowering(reason: "Oprește") == nil)
        #expect(authenticator.prompts == 3)
    }

    @Test func aPasscodeSetLaterBringsTheLocksBack() async {
        let authenticator = FakeAuthenticator(.succeed)
        authenticator.hasPhoneLock = false
        let vault = vault(authenticator)
        #expect(!vault.isLocked(sectionIsSensitive: true))

        authenticator.hasPhoneLock = true
        vault.appWillEnterForeground()
        #expect(vault.phoneHasLock, "Read again when the app comes back")
        #expect(vault.isLocked(sectionIsSensitive: true), "The chosen locks lock again")
        #expect(vault.isAppLocked)

        #expect(await vault.unlock(reason: "Acte") == .success)
        #expect(authenticator.prompts == 1)
        #expect(!vault.isLocked(sectionIsSensitive: true))
    }

    @Test func aPasscodeRemovedLaterOpensEverything() async {
        let authenticator = FakeAuthenticator(.fail)
        let vault = vault(authenticator)
        #expect(vault.isLocked(sectionIsSensitive: true))

        authenticator.hasPhoneLock = false
        #expect(await vault.unlock(reason: "Acte") == .success, "Read again before asking")
        #expect(authenticator.prompts == 0)
        #expect(!vault.isLocked(sectionIsSensitive: true))
    }
}
