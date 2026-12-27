package org.saga2eventb.rodin.ui;

import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.wizard.Wizard;
import org.eclipse.ui.INewWizard;
import org.eclipse.ui.IWorkbench;
import org.saga2eventb.rodin.core.RodinProjectCreator;
import org.saga2eventb.rodin.core.SagaSpec;

import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * End-to-end Rodin New Project Wizard:
 *  Page 1: Import & Normalize any crawled Saga case study (.json/.yaml/.bpmn/.java/.saga)
 *  Page 2: Review/edit .saga spec and choose target Rodin Project
 *  Finish: Create native Rodin Project (.buc/.bum), run Full Build + Auto-Prover, report POs.
 */
public class SagaImportWizard extends Wizard implements INewWizard {

    private SagaImportWizardPage importPage;
    private SagaSpecEditorPage editorPage;

    public SagaImportWizard() {
        setWindowTitle("Saga2Event-B — Import Saga Workflow and Verify in Rodin");
        setNeedsProgressMonitor(true);
    }

    @Override
    public void init(IWorkbench workbench, IStructuredSelection selection) {
        // No selection state required
    }

    @Override
    public void addPages() {
        importPage = new SagaImportWizardPage();
        editorPage = new SagaSpecEditorPage();
        addPage(importPage);
        addPage(editorPage);
    }

    @Override
    public void createPageControls(org.eclipse.swt.widgets.Composite pageContainer) {
        super.createPageControls(pageContainer);
        if (importPage != null && importPage.getNormalizedSpec() != null) {
            editorPage.loadSpec(importPage.getNormalizedSpec());
        }
    }

    void syncNormalizedSpecToEditorPage(SagaSpec spec) {
        if (editorPage != null) {
            editorPage.loadSpec(spec);
        }
    }

    @Override
    public boolean performFinish() {
        final String projectName = editorPage.getProjectName();
        final boolean overwrite = editorPage.isOverwriteExisting();
        final boolean autoBuild = editorPage.isRunAutoBuild();
        final SagaSpec spec;
        try {
            spec = editorPage.getValidatedSpec();
        } catch (Exception ex) {
            MessageDialog.openError(getShell(), "Invalid Saga Specification", ex.getMessage());
            return false;
        }

        final AtomicReference<RodinProjectCreator.VerificationSummary> summaryRef = new AtomicReference<>();
        try {
            getContainer().run(true, false, monitor -> {
                try {
                    RodinProjectCreator.VerificationSummary summary = RodinProjectCreator.createAndVerifyProject(
                            projectName, spec, overwrite, autoBuild, monitor);
                    summaryRef.set(summary);
                } catch (Exception e) {
                    throw new InvocationTargetException(e);
                }
            });

            RodinProjectCreator.VerificationSummary summary = summaryRef.get();
            if (summary != null) {
                MessageDialog.openInformation(
                        getShell(),
                        "Saga2Event-B — Rodin Verification Complete",
                        summary.formatReport());
            }
            return true;
        } catch (InvocationTargetException e) {
            Throwable cause = e.getTargetException() != null ? e.getTargetException() : e;
            MessageDialog.openError(getShell(), "Rodin Project Generation Failed",
                    cause.getClass().getSimpleName() + ": " + cause.getMessage());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
