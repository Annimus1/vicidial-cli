package dev.pablo.api.did;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;

import dev.pablo.api.InputValidator;
import dev.pablo.models.DidModel;
import picocli.CommandLine.Command;
import picocli.CommandLine.Help.Ansi;
import picocli.CommandLine.Option;

/**
 * Removes DIDs from a Vicidial instance.
 *
 * <p>
 * Replaces the {@code deleteDIDs -m SINGLE|MULTIPLE|GROUP} modes. The three
 * selectors are mutually exclusive options instead of a mode enum, so the command
 * reads as what it does rather than as a mode name.
 * </p>
 */
@Command(name = "remove", description = {
    "Remove DIDs from the instance.",
    "",
    "Select the DIDs to remove with exactly one of:",
    "  --did <number>     a single DID",
    "  --file <path>      one DID per line",
    "  --group <group>    every DID assigned to a user group",
    "",
    "A bulk removal asks for confirmation first. Use --dry-run to preview and",
    "--force to skip the prompt.",
    "",
    "Also remove the outbound caller id from a CID group:",
    "  --cid <group>      CID group to clean up",
    "  --areacode <value> NONE (default), areacode, state or ---ALL---",
    "  --state <XX>       state code to use as the areacode",
    "  --all              use ---ALL--- as the areacode",
    "",
    "Examples:",
    "  vicidial-cli did remove --did 15551234567",
    "  vicidial-cli did remove --file /path/to/dids.txt",
    "  vicidial-cli did remove --group SALES_TEAM --dry-run",
    "  vicidial-cli did remove --group SALES_TEAM --force",
    "  vicidial-cli did remove --did 15551234567 --cid SALES_CID",
    "  vicidial-cli did remove --file /path/to/dids.txt --cid SALES_CID --state FL"
}, mixinStandardHelpOptions = true)
public class DidRemoveCommand implements Callable<Integer> {

    @Option(names = { "-d",
        "--did" }, description = "A single DID to remove. Must start with '1' and be 11 digits.", defaultValue = "")
    private String did;

    @Option(names = { "-f",
        "--file" }, description = "Path to a file with one DID per line.", defaultValue = "")
    private String file;

    @Option(names = { "-g",
        "--group" }, description = "Remove every DID assigned to this user group.", defaultValue = "")
    private String group;

    @Option(names = { "-c",
        "--cid" }, description = "Also remove each DID from this CID group.", defaultValue = "")
    private String cidGroup;

    @Option(names = { "--areacode" }, description = "CID group areacode, a state code, NONE or ---ALL---.",
        defaultValue = "")
    private String areacode;

    @Option(names = { "--state" }, description = "State code to use as the CID group areacode, e.g. FL.",
        defaultValue = "")
    private String state;

    @Option(names = { "--all" }, description = "Use ---ALL--- as the CID group areacode.", defaultValue = "false")
    private boolean allAreacodes;

    @Option(names = { "--dry-run" }, description = "Show what would be removed without changing anything.", defaultValue = "false")
    private boolean dryRun;

    @Option(names = { "--force" }, description = "Remove without asking for confirmation.", defaultValue = "false")
    private boolean force;

    private final DidRepository repository;

    public DidRemoveCommand() {
        this(new DidRepository());
    }

    DidRemoveCommand(DidRepository repository) {
        this.repository = repository;
    }

    @Override
    public Integer call() throws Exception {
        int selectors = 0;

        if (!did.isBlank()) {
            selectors++;
        }
        if (!file.isBlank()) {
            selectors++;
        }
        if (!group.isBlank()) {
            selectors++;
        }

        if (selectors == 0) {
            System.err.println(Ansi.AUTO.text("❌ @|red Provide one of --did, --file or --group. |@"));
            return 1;
        }

        if (selectors > 1) {
            System.err.println(Ansi.AUTO.text("❌ @|red --did, --file and --group cannot be combined. |@"));
            return 1;
        }

        if (!group.isBlank() && !InputValidator.isValidIdentifier(group.trim(), 1, 40)) {
            System.err.println(Ansi.AUTO.text(
                    "❌ @|red Invalid --group: use 1 to 40 letters, digits, underscores or hyphens. |@"));
            return 1;
        }

        if (!cidGroup.isBlank() && !InputValidator.isValidIdentifier(cidGroup.trim(), 1, 40)) {
            System.err.println(Ansi.AUTO.text(
                    "❌ @|red Invalid --cid: use 1 to 40 letters, digits, underscores or hyphens. |@"));
            return 1;
        }

        String resolvedAreacode = "";

        if (!cidGroup.isBlank()) {
            try {
                resolvedAreacode = DidRepository.resolveAreacode(areacode, state, allAreacodes);
            } catch (IllegalArgumentException e) {
                System.err.println(Ansi.AUTO.text("❌ @|red " + e.getMessage() + " |@"));
                return 1;
            }
        } else if (!areacode.isBlank() || !state.isBlank() || allAreacodes) {
            System.err.println(Ansi.AUTO.text("❌ @|red --areacode, --state and --all require --cid. |@"));
            return 1;
        }

        List<DidModel> dids = repository.fetchAll();
        List<DidModel> targets;

        try {
            targets = resolveTargets(dids);
        } catch (IOException e) {
            System.err.println(Ansi.AUTO.text("❌ @|red " + e.getMessage() + " |@"));
            return 1;
        }

        if (targets.isEmpty()) {
            System.err.println(Ansi.AUTO.text("❌ @|red No matching DIDs to remove. |@"));
            return 1;
        }

        warnAboutProtected(targets);

        if (!cidGroup.isBlank()) {
            System.out.println(Ansi.AUTO.text("@|blue Also removing from CID group '" + cidGroup.trim()
                    + "' (areacode=" + resolvedAreacode + "). |@"));
        }

        DidTable.print(targets, dryRun ? "Would remove" : "Removing");

        if (dryRun) {
            System.out.println(Ansi.AUTO.text("@|yellow Dry run, nothing was removed. |@"));
            return 0;
        }

        if (targets.size() > 1 && !force && !confirm(targets)) {
            System.out.println(Ansi.AUTO.text("@|yellow Cancelled, nothing was removed. |@"));
            return 1;
        }

        return removeAll(targets, resolvedAreacode);
    }

    /**
     * Warns when the selection includes the seeded default DID.
     *
     * <p>
     * Reported before the preview so a group removal that sweeps up the default
     * does not hide it in the middle of the table.
     * </p>
     *
     * @param targets the DIDs selected for removal
     */
    private static void warnAboutProtected(List<DidModel> targets) {
        boolean included = targets.stream().anyMatch(did -> did.getId() == DidRepository.PROTECTED_DID_ID);

        if (included) {
            System.out.println(Ansi.AUTO.text("🛡️ @|yellow ID " + DidRepository.PROTECTED_DID_ID
                    + " is the default DID and will be skipped. |@"));
        }
    }

    /**
     * Resolves the selected option into the DIDs it matches.
     *
     * @param dids every DID on the instance
     * @return the DIDs to remove, empty when the selector matched nothing
     * @throws IOException if the file named by {@code --file} cannot be read
     */
    private List<DidModel> resolveTargets(List<DidModel> dids) throws IOException {
        if (!did.isBlank()) {
            DidModel match = findSingle(did, dids);

            return match == null ? List.of() : List.of(match);
        }

        if (!group.isBlank()) {
            List<DidModel> matches = DidRepository.findByGroup(dids, group);
            System.out.println(Ansi.AUTO.text("@|blue " + matches.size() + " DID(s) assigned to group '" + group.trim()
                    + "'. |@"));
            return matches;
        }

        return findFromFile(dids, Paths.get(file.trim()));
    }

    /**
     * Looks up a single DID, reporting why it cannot be used.
     *
     * @param callerId the number requested by the user
     * @param dids     every DID on the instance
     * @return the matching DID, or null when it is not present
     */
    private DidModel findSingle(String callerId, List<DidModel> dids) {
        if (!DidRepository.isValidFormat(callerId)) {
            System.err.println(Ansi.AUTO.text("❌ @|red " + DidRepository.formatError(callerId) + " |@"));
            return null;
        }

        DidModel match = DidRepository.findByCallerId(dids, callerId);

        if (match == null) {
            System.err.println(Ansi.AUTO.text("❌ @|red DID " + callerId.trim() + " is not on the instance. |@"));
        }

        return match;
    }

    /**
     * Reads DIDs from a file and resolves the ones that exist on the instance.
     *
     * <p>
     * Invalid lines are reported and skipped so one bad entry does not abort a
     * bulk removal.
     * </p>
     *
     * @param dids  every DID on the instance
     * @param path  the file to read
     * @return the DIDs to remove
     * @throws IOException if the file cannot be read
     */
    private List<DidModel> findFromFile(List<DidModel> dids, Path path) throws IOException {
        if (!Files.exists(path) || !Files.isRegularFile(path)) {
            throw new IOException("Invalid path: " + path.toAbsolutePath());
        }

        List<DidModel> matches = new ArrayList<>();

        for (String line : Files.readAllLines(path)) {
            String candidate = line.trim();

            if (candidate.isEmpty() || candidate.startsWith("#")) {
                continue;
            }

            if (!DidRepository.isValidFormat(candidate)) {
                System.err.println(Ansi.AUTO.text("⚠️ @|yellow Skipped invalid DID: " + candidate + " |@"));
                continue;
            }

            DidModel match = DidRepository.findByCallerId(dids, candidate);

            if (match == null) {
                System.err.println(Ansi.AUTO
                        .text("⚠️ @|yellow Skipped, not on the instance: " + candidate + " |@"));
            } else {
                matches.add(match);
            }
        }

        return matches;
    }

    /**
     * Asks the user to confirm a bulk removal.
     *
     * <p>
     * A non-interactive stdin is treated as a decline, so a script cannot remove a
     * group of DIDs by accident.
     * </p>
     *
     * @param targets the DIDs that would be removed
     * @return true when the user confirmed
     */
    private boolean confirm(List<DidModel> targets) {
        Set<String> numbers = new LinkedHashSet<>();

        for (DidModel did : targets) {
            numbers.add(DidRepository.callerIdOrDash(did));
        }

        System.out.print(Ansi.AUTO.string("@|yellow Remove " + targets.size() + " DID(s) ["
                + String.join(", ", numbers) + "]? [y/N] |@"));
        System.out.flush();

        try {
            BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            String answer = reader.readLine();

            if (answer == null) {
                System.out.println();
                return false;
            }

            String normalized = answer.trim().toLowerCase();

            return normalized.equals("y") || normalized.equals("yes");
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Removes each DID, reporting failures without stopping the run.
     *
     * @param targets  the DIDs to remove
     * @param areacode the resolved CID group areacode
     * @return 0 when every removal succeeded, 1 when any failed
     */
    private int removeAll(List<DidModel> targets, String areacode) {
        int failed = 0;

        for (DidModel did : targets) {
            if (!removeOne(did, areacode)) {
                failed++;
            }
        }

        System.out.println();

        if (failed == 0) {
            System.out.println(Ansi.AUTO.text("@|green ✅ Removed " + targets.size() + " DID(s). |@"));
            return 0;
        }

        System.err.println(Ansi.AUTO.text("❌ @|red " + failed + " of " + targets.size() + " DID(s) could not be removed. |@"));
        return 1;
    }

    /**
     * Removes a single DID, protecting the seeded default.
     *
     * <p>
     * When a CID group was given, the outbound caller id is removed from it
     * before the inbound DID, so the DID is not left dialable after removal.
     * </p>
     *
     * @param did      the DID to remove
     * @param areacode the resolved CID group areacode
     * @return true when the removal succeeded
     */
    private boolean removeOne(DidModel did, String areacode) {
        if (did.getId() == DidRepository.PROTECTED_DID_ID) {
            System.out.println(Ansi.AUTO.text("@|red Skipped ID " + did.getId()
                    + ", the default DID cannot be removed. |@"));
            return true;
        }

        boolean ok = true;

        if (!cidGroup.isBlank()) {
            ok = removeCidEntry(did, areacode);
        }

        try {
            repository.remove(did.getId());
            System.out.println(Ansi.AUTO.text("@|green ✅ ID: " + did.getId() + " DID: "
                    + DidRepository.callerIdOrDash(did) + " removed. |@"));
        } catch (IOException e) {
            System.err.println(Ansi.AUTO.text("❌ @|red I/O error removing DID ID: " + did.getId() + " |@"));
            ok = false;
        } catch (InterruptedException e) {
            System.err.println(Ansi.AUTO.text("❌ @|red Removal interrupted for DID ID: " + did.getId() + " |@"));
            Thread.currentThread().interrupt();
            ok = false;
        }

        return ok;
    }

    /**
     * Removes the DID's outbound caller id from the selected CID group.
     *
     * @param did      the DID whose outbound caller id should be removed
     * @param areacode the resolved CID group areacode
     * @return true when the CID entry was removed or already absent
     */
    private boolean removeCidEntry(DidModel did, String areacode) {
        String callerId = did.getCallerId();

        if (callerId == null || callerId.isBlank()) {
            System.err.println(Ansi.AUTO.text("⚠️ @|yellow Skipped CID cleanup for ID " + did.getId()
                    + ", the caller id was not parsed. |@"));
            return false;
        }

        String outboundCid = DidRepository.cidNumber(callerId);

        try {
            String response = repository.removeCidGroupEntry(cidGroup.trim(), areacode, outboundCid);

            if (isCidRemoved(response)) {
                System.out.println(Ansi.AUTO.text("@|green ✅|@ CID " + outboundCid + " removed from "
                        + cidGroup.trim() + " (areacode=" + areacode + ")"));
                return true;
            }

            System.err.println(Ansi.AUTO.text("⚠️ @|yellow CID " + outboundCid + " was not removed from "
                    + cidGroup.trim() + ": " + responseMessage(response) + " |@"));
            return false;
        } catch (IOException e) {
            System.err.println(Ansi.AUTO.text("⚠️ @|yellow I/O error removing CID " + outboundCid + ": "
                    + e.getMessage() + " |@"));
            return false;
        } catch (InterruptedException e) {
            System.err.println(Ansi.AUTO.text("⚠️ @|yellow CID removal interrupted for " + outboundCid + " |@"));
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static boolean isCidRemoved(String response) {
        if (response == null || response.isBlank()) {
            return false;
        }

        String upper = response.trim().toUpperCase(Locale.ROOT);

        return upper.startsWith("SUCCESS") || upper.contains("HAS NO ENTRIES");
    }

    private static String responseMessage(String response) {
        if (response == null || response.isBlank()) {
            return "empty response";
        }

        for (String line : response.split("\\R")) {
            if (!line.isBlank()) {
                return line.trim();
            }
        }

        return response.trim();
    }
}
