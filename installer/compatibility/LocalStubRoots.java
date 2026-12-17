package com.jetbrains.python.sdk;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.projectRoots.SdkModificator;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.util.Processor;
import com.jetbrains.python.codeInsight.typing.PyBundledStubs;
import com.jetbrains.python.codeInsight.typing.PyTypeShed;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static com.intellij.openapi.roots.OrderRootType.CLASSES;

/** Used only during project SDK refresh in the pinned PythonCore. */
final class LocalStubRoots {
    private LocalStubRoots() {}

    private static boolean managed(VirtualFile file, Set<VirtualFile> explicit) {
        VirtualFile parent = file.getParent();
        return parent != null && !explicit.contains(file)
                && (parent.equals(PyTypeShed.INSTANCE.getThirdPartyStubRoot())
                    || parent.equals(PyBundledStubs.INSTANCE.getRoot()));
    }

    // Keep automatically added .pyi paths until PythonCore has refreshed the package snapshot.
    // Both entry points schedule the package phase when a project is present.
    // Standalone setup without a project cannot rely on a later refresh.
    static List<VirtualFile> retainStubs(Sdk sdk, List<VirtualFile> base, boolean force, Project project) {
        if (project == null || force || PythonSdkUtil.isRemote(sdk)
                || !(sdk.getSdkAdditionalData() instanceof PythonSdkAdditionalData data)) return base;
        var current = List.of(sdk.getRootProvider().getFiles(CLASSES));
        if (!current.containsAll(base)) return base;
        var explicit = data.getAddedPathFiles();
        for (var file : current) if (!base.contains(file) && !managed(file, explicit)) return base;
        return current;
    }

    static Processor<SdkModificator> reconcile(Processor<SdkModificator> original, Sdk sdk, List<VirtualFile> stubs) {
        if (PythonSdkUtil.isRemote(sdk) || !(sdk.getSdkAdditionalData() instanceof PythonSdkAdditionalData))
            return original;
        return model -> {
            if (!(model.getSdkAdditionalData() instanceof PythonSdkAdditionalData data)) return original.process(model);
            var explicit = data.getAddedPathFiles();
            var missing = new LinkedHashSet<>(stubs);
            boolean changed = false;
            for (var file : model.getRoots(CLASSES)) {
                if (!missing.remove(file) && managed(file, explicit)) {
                    model.removeRoot(file, CLASSES);
                    changed = true;
                }
            }
            for (var file : missing) model.addRoot(PythonSdkType.getSdkRootVirtualFile(file), CLASSES);
            return changed || !missing.isEmpty();
        };
    }
}
