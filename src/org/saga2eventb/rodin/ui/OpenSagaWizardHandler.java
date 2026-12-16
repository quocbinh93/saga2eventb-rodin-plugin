package org.saga2eventb.rodin.ui;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.jface.wizard.WizardDialog;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.handlers.HandlerUtil;

/**
 * Launches the Saga2Event-B Import & Verification Wizard directly from Rodin's
 * top-level "Saga2Event-B" menu.
 */
public class OpenSagaWizardHandler extends AbstractHandler {

    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        Shell shell = HandlerUtil.getActiveShell(event);
        SagaImportWizard wizard = new SagaImportWizard();
        WizardDialog dialog = new WizardDialog(shell, wizard);
        dialog.setPageSize(760, 520);
        dialog.open();
        return null;
    }
}
