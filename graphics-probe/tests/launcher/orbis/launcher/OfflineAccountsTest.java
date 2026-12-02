package orbis.launcher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Offline profiles are local identities and never depend on Microsoft authentication. */
public final class OfflineAccountsTest {
    private OfflineAccountsTest() { }

    public static void main(String[] args) throws Exception {
        run(args.length == 0 ? Files.createTempDirectory("offline-accounts-") : Path.of(args[0]));
        System.out.println("Independent offline account tests passed");
    }

    static void run(Path root) throws Exception {
        Path home = root.resolve("home"), runner = root.resolve("runner");
        AccountStore store = new AccountStore(home, runner);

        // A new installation can create and use an offline profile without any Microsoft setup.
        check(store.list().isEmpty(), "a fresh account store starts empty");
        check(!store.hasOwnedMinecraft(), "an offline profile must not grant Minecraft ownership");
        AccountStore.Account offline = add(store, "LocalPlayer");
        check(offline.kind().equals("offline"), "creates an explicit offline profile");
        check(offline.uuid().equals("c6d762506d42328ebfce7a3312675f70"),
                "uses Minecraft's standard offline UUID");
        check(!store.hasOwnedMinecraft(), "creating an offline profile does not unlock owned-game installs");
        rejected(() -> add(store, "LocalPlayer"), "duplicate offline names are rejected");
        rejected(() -> add(store, "bad name"), "offline names must be valid Minecraft names");

        store.selectDefault(offline.id());
        AccountStore reopened = new AccountStore(home, runner);
        check(reopened.resolveAccount("").id().equals(offline.id()), "offline selection survives restart");

        // There is deliberately no microsoft-auth.properties: local launch must not contact Microsoft.
        AccountStore.Session session = new MicrosoftAuthClient(reopened, home).refresh(offline.id());
        check(session.username().equals("LocalPlayer") && session.uuid().equals(offline.uuid()),
                "offline launch uses its own identity");
        check(session.accessToken().equals("0") && session.userType().equals("legacy")
                && session.xuid().isEmpty() && session.clientId().isEmpty(),
                "offline sessions contain no premium authentication tokens");
        check(LaunchRequest.decode(LaunchRequest.create("instance", offline.id()).encode())
                .accountId().equals(offline.id()), "offline identity survives the restart request");

        // Microsoft sign-in is an independent optional account type, not a prerequisite for offline play.
        reopened.putMicrosoft("0123456789abcdef0123456789abcdef", "Owner", "client", "refresh");
        check(reopened.hasOwnedMinecraft(), "a saved Microsoft account still unlocks owned-game installs");
        check(new MicrosoftAuthClient(reopened, home).refresh(offline.id()).username().equals("LocalPlayer"),
                "offline profile remains usable alongside a Microsoft account");
        reopened.remove("0123456789abcdef0123456789abcdef");
        check(!reopened.hasOwnedMinecraft(), "signing out removes the saved ownership grant");
        check(reopened.get(offline.id()) != null, "signing out preserves offline profiles");
        check(new MicrosoftAuthClient(reopened, home).refresh(offline.id()).username().equals("LocalPlayer"),
                "offline launch still works after Microsoft sign-out");

        // Even invalidated Microsoft credentials do not affect local offline identities.
        reopened.putMicrosoft("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "OtherOwner", "client", "refresh2");
        reopened.clearCredential("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        check(!reopened.hasOwnedMinecraft(), "metadata without saved credentials cannot unlock installs");
        check(new MicrosoftAuthClient(reopened, home).refresh(offline.id()).username().equals("LocalPlayer"),
                "offline launch works when Microsoft credentials are unavailable");
        reopened.remove("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        AccountStore afterSignOut = new AccountStore(home, runner);
        check(afterSignOut.defaultAccount() != null && afterSignOut.defaultAccount().id().equals(offline.id()),
                "offline profile remains selected after the last Microsoft account is removed");
        check(new MicrosoftAuthClient(afterSignOut, home).refresh(offline.id()).username().equals("LocalPlayer"),
                "offline profile remains usable after restart without Microsoft credentials");

        // A failed metadata write during sign-out must not make the offline profile depend on Microsoft.
        Path failureHome = root.resolve("storage-failure");
        AccountStore failing = new AccountStore(failureHome, runner);
        AccountStore.Account retained = add(failing, "LocalPlayer");
        failing.selectDefault(retained.id());
        failing.putMicrosoft("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "Owner", "client", "refresh");
        Path metadata = failureHome.resolve("accounts/accounts.json");
        byte[] previousMetadata = Files.readAllBytes(metadata);
        Files.delete(metadata);
        Files.createDirectory(metadata); // Force metadata replacement to fail after credentials are cleared.
        rejected(() -> failing.remove("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"),
                "sign-out reports metadata storage failure");
        check(new MicrosoftAuthClient(failing, failureHome).refresh(retained.id()).username().equals("LocalPlayer"),
                "offline profile remains usable after a failed Microsoft sign-out write");
        Files.delete(metadata);
        Files.write(metadata, previousMetadata);
        AccountStore recovered = new AccountStore(failureHome, runner);
        check(recovered.get(retained.id()) != null, "restart retains offline profile after partial sign-out");
        check(new MicrosoftAuthClient(recovered, failureHome).refresh(retained.id()).username().equals("LocalPlayer"),
                "restart preserves offline launch without Microsoft credentials");
    }

    private static AccountStore.Account add(AccountStore store, String name) throws IOException {
        return store.putOffline(name);
    }

    @FunctionalInterface private interface Operation { void run() throws Exception; }
    private static void rejected(Operation action, String message) throws Exception {
        try { action.run(); } catch (IOException | IllegalArgumentException expected) { return; }
        throw new AssertionError(message);
    }
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
