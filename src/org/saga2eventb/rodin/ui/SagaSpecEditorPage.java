package org.saga2eventb.rodin.ui;

import org.eclipse.jface.wizard.WizardPage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.ModifyEvent;
import org.eclipse.swt.events.ModifyListener;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import org.saga2eventb.rodin.core.SagaSpec;

/**
 * Wizard Page 2: Review and customize the normalized .saga specification, configure
 * target Rodin Project name and auto-verification options, and validate before generating
 * native .buc/.bum Event-B models.
 */
public class SagaSpecEditorPage extends WizardPage {

    private Text projectNameText;
    private Button overwriteCheck;
    private Button autoBuildCheck;
    private Text specEditorText;
    private Label validationLabel;

    public SagaSpecEditorPage() {
        super("sagaSpecEditorPage");
        setTitle("Step 2: Review Normalized .saga Specification and Target Rodin Project");
        setDescription("Customize service/event names, Pivot step, or bounds, then click Finish to generate native .buc/.bum models and run Rodin's Auto-Prover.");
    }

    @Override
    public void createControl(Composite parent) {
        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(3, false));

        Label projLbl = new Label(container, SWT.NONE);
        projLbl.setText("Rodin Project Name:");

        projectNameText = new Text(container, SWT.BORDER);
        projectNameText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        projectNameText.addModifyListener(new ModifyListener() {
            @Override
            public void modifyText(ModifyEvent e) {
                validatePage();
            }
        });

        overwriteCheck = new Button(container, SWT.CHECK);
        overwriteCheck.setText("Overwrite files if Rodin project already exists");
        overwriteCheck.setSelection(true);
        overwriteCheck.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));

        autoBuildCheck = new Button(container, SWT.CHECK);
        autoBuildCheck.setText("Run Rodin Full Build (Static Checker + POG + Auto-Prover) immediately");
        autoBuildCheck.setSelection(true);
        autoBuildCheck.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));

        Label specLbl = new Label(container, SWT.NONE);
        specLbl.setText("Standardized .saga Specification (Editable):");
        specLbl.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        Button validateBtn = new Button(container, SWT.PUSH);
        validateBtn.setText("Validate / Format");
        validateBtn.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                try {
                    SagaSpec parsed = SagaSpec.parse(specEditorText.getText());
                    specEditorText.setText(parsed.toCanonicalText());
                    validationLabel.setText("Valid: " + parsed.sagaTitle + " (PREFIX=" + parsed.prefix + ", " + parsed.steps.size() + " steps OK)");
                    setErrorMessage(null);
                    setPageComplete(true);
                } catch (Exception ex) {
                    validationLabel.setText("Invalid specification.");
                    setErrorMessage(ex.getMessage());
                    setPageComplete(false);
                }
            }
        });

        specEditorText = new Text(container, SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.H_SCROLL);
        GridData specGd = new GridData(SWT.FILL, SWT.FILL, true, true, 3, 1);
        specGd.heightHint = 240;
        specEditorText.setLayoutData(specGd);
        specEditorText.addModifyListener(new ModifyListener() {
            @Override
            public void modifyText(ModifyEvent e) {
                validatePage();
            }
        });

        validationLabel = new Label(container, SWT.NONE);
        validationLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));
        validationLabel.setText("Ready.");

        setControl(container);
    }

    public void loadSpec(SagaSpec spec) {
        if (spec == null || specEditorText == null || specEditorText.isDisposed()) {
            return;
        }
        specEditorText.setText(spec.toCanonicalText());
        projectNameText.setText(spec.prefix + "Verification");
        validatePage();
    }

    private void validatePage() {
        String pName = projectNameText == null ? "" : projectNameText.getText().trim();
        if (pName.isEmpty()) {
            setErrorMessage("Rodin Project Name must not be empty.");
            setPageComplete(false);
            return;
        }
        if (!pName.matches("[A-Za-z0-9_\\-]+")) {
            setErrorMessage("Rodin Project Name may only contain letters, digits, '_' or '-'.");
            setPageComplete(false);
            return;
        }
        try {
            SagaSpec parsed = SagaSpec.parse(specEditorText.getText());
            validationLabel.setText("Valid: " + parsed.sagaTitle + " -> will generate 7 Event-B components (.buc/.bum) + TestOracles.md");
            setErrorMessage(null);
            setPageComplete(true);
        } catch (Exception ex) {
            validationLabel.setText("Spec error: " + ex.getMessage());
            setErrorMessage(ex.getMessage());
            setPageComplete(false);
        }
    }

    public String getProjectName() {
        return projectNameText.getText().trim();
    }

    public boolean isOverwriteExisting() {
        return overwriteCheck.getSelection();
    }

    public boolean isRunAutoBuild() {
        return autoBuildCheck.getSelection();
    }

    public SagaSpec getValidatedSpec() {
        return SagaSpec.parse(specEditorText.getText());
    }
}
