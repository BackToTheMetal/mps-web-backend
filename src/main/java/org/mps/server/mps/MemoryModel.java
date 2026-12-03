package org.mps.server.mps;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import jetbrains.mps.smodel.EditableModelDescriptor;
import jetbrains.mps.smodel.FastNodeFinder;
import jetbrains.mps.smodel.ModelLoadResult;
import jetbrains.mps.smodel.SModel;
import jetbrains.mps.smodel.loading.ModelLoadingState;
import org.jetbrains.mps.openapi.model.SModelReference;
import org.jetbrains.mps.openapi.model.SaveOptions;
import org.jetbrains.mps.openapi.model.SaveResult;
import org.jetbrains.mps.openapi.persistence.NullDataSource;

/**
 * In-memory editable MPS model descriptor whose persistence lifecycle is managed by the server.
 */
public final class MemoryModel extends EditableModelDescriptor implements FastNodeFinder.Factory {
    public MemoryModel(SModelReference reference) {
        super(reference, new NullDataSource());
    }

    @Override
    protected ModelLoadResult<SModel> createModel() {
        return new ModelLoadResult<>(new SModel(getReference()), ModelLoadingState.FULLY_LOADED);
    }

    @Override
    public FastNodeFinder createNodeFinder(org.jetbrains.mps.openapi.model.SModel model) {
        return getSModel().createFastNodeFinder();
    }

    @Override
    public boolean isReadOnly() {
        return false;
    }

    @Override
    public void save() {
        setChanged(false);
    }

    @Override
    public CompletionStage<SaveResult> save(SaveOptions options) {
        save();
        return CompletableFuture.completedFuture(SaveResult.NOT_CHANGED);
    }

    @Override
    public void reloadFromSource() {
    }

    @Override
    public void unload() {
    }
}
