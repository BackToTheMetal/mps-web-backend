package org.mps.server.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.mps.server.model.BranchCheckout;
import org.mps.server.model.BranchKey;
import org.mps.server.model.CommitInfo;
import org.mps.server.model.ConflictException;
import org.mps.server.model.Digests;
import org.mps.server.model.JsonCodec;
import org.mps.server.model.Manifest;
import org.mps.server.model.Receipt;
import org.mps.server.model.ReceiptOperation;
import org.mps.server.model.WorkingCopyState;
import org.mps.server.repository.ModelStorageRepository;

final class CheckoutSupport {
    private CheckoutSupport() {
    }

    static BranchCheckout clean(BranchKey key, String name, long sequence, String head) {
        return new BranchCheckout(key, name, sequence, new WorkingCopyState(UUID.randomUUID().toString(), 0, head, 0, 0, false), Manifest.empty(), 0, Map.of());
    }

    static BranchCheckout published(BranchCheckout previous, String head) {
        return published(previous, head, 0, 0);
    }

    static BranchCheckout published(BranchCheckout previous, String head, long pendingEdits, int changedRoots) {
        final WorkingCopyState state = new WorkingCopyState(previous.state().epoch(), previous.state().revision() + 1, head, pendingEdits, changedRoots, false);
        return new BranchCheckout(previous.key(), previous.name(), previous.sequence() + 1, state, Manifest.empty(), state.revision(), Map.of());
    }

    static void expect(BranchCheckout copy, String epoch, long revision, String head) {
        expectEpoch(copy, epoch);
        if (copy.state().revision() != revision) {
            throw stale();
        }
        expectHead(copy, head);
    }

    static void expectEpoch(BranchCheckout copy, String epoch) {
        if (!copy.state().epoch().equals(epoch)) {
            throw stale();
        }
    }

    static void expectHead(BranchCheckout copy, String head) {
        if (head != null && !copy.state().head().equals(head)) {
            throw new ConflictException("The branch head changed. Refresh the working copy before retrying.");
        }
    }

    static ConflictException stale() {
        return new ConflictException("The working copy changed. Refresh it before retrying.");
    }

    static CommitInfo newCommit(String message, int edits, List<String> parents) {
        return new CommitInfo(UUID.randomUUID().toString(), parents.isEmpty() ? null : parents.getFirst(), message, Instant.now().toString(), edits, parents);
    }

    static String fingerprint(Object command) {
        return Digests.sha256(JsonCodec.write(command));
    }

    static Receipt receipt(ReceiptOperation operation, String id, String fingerprint, Object result) {
        return new Receipt(operation, id == null ? fingerprint : id, fingerprint, result == null ? "" : JsonCodec.write(result));
    }

    static <T> Optional<T> replay(ModelStorageRepository store, BranchKey key, ReceiptOperation operation, String id, String fingerprint, Class<T> type) {

        final Optional<Receipt> saved = store.findReceipt(key, operation, id == null ? fingerprint : id);
        if (saved.isEmpty()) {
            return Optional.empty();
        }
        final Receipt receipt = saved.get();
        if (!receipt.fingerprint().equals(fingerprint)) {
            throw new ConflictException("This request ID was already used for a different request.");
        }
        return Optional.of(JsonCodec.read(receipt.resultJson(), type));
    }
}
