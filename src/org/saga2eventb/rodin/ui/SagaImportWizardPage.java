package org.saga2eventb.rodin.ui;

import org.eclipse.jface.wizard.WizardPage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import org.saga2eventb.rodin.core.SagaCaseStudyImporter;
import org.saga2eventb.rodin.core.SagaSpec;

import java.nio.file.Path;

/**
 * Wizard Page 1: Load any crawled Saga case study file (.json, .yaml, .bpmn, .java, .saga)
 * or paste raw workflow text, auto-detect its framework format, and normalize it to a
 * standard {@link SagaSpec}.
 */
public class SagaImportWizardPage extends WizardPage {

    private Text filePathText;
    private Label formatLabel;
    private Text rawPreviewText;
    private Text extractionLogText;
    private SagaCaseStudyImporter.ImportResult lastResult;

    public SagaImportWizardPage() {
        super("sagaImportPage");
        setTitle("Step 1: Import and Normalize Saga Workflow");
        setDescription("Select any Saga workflow (Seata JSON, Orkes Conductor, AWS ASL, Camunda BPMN, DTM, SonataFlow, LRA, Eventuate/Temporal, or .saga).");
    }

    @Override
    public void createControl(Composite parent) {
        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new GridLayout(3, false));

        Label fileLabel = new Label(container, SWT.NONE);
        fileLabel.setText("Source File:");

        filePathText = new Text(container, SWT.BORDER);
        filePathText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        filePathText.setMessage("Browse a .json / .yaml / .bpmn / .java / .go / .ts / .saga file...");

        Button browseBtn = new Button(container, SWT.PUSH);
        browseBtn.setText("Browse...");
        browseBtn.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                FileDialog dlg = new FileDialog(getShell(), SWT.OPEN);
                dlg.setText("Select Saga Workflow File");
                dlg.setFilterExtensions(new String[] {
                        "*.saga;*.json;*.yaml;*.yml;*.bpmn;*.xml;*.java;*.go;*.ts",
                        "*.saga",
                        "*.json",
                        "*.yaml;*.yml",
                        "*.bpmn;*.xml",
                        "*.java;*.go;*.ts",
                        "*.*"
                });
                String chosen = dlg.open();
                if (chosen != null) {
                    filePathText.setText(chosen);
                    loadAndNormalizeFile(chosen);
                }
            }
        });

        Label fmtTitle = new Label(container, SWT.NONE);
        fmtTitle.setText("Detected Format:");

        formatLabel = new Label(container, SWT.NONE);
        formatLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        formatLabel.setText("(None loaded yet — or click 'Use Default E-Commerce Template')");

        Button defaultBtn = new Button(container, SWT.PUSH);
        defaultBtn.setText("Use Default E-Commerce Template");
        defaultBtn.setLayoutData(new GridData(SWT.LEFT, SWT.CENTER, false, false, 2, 1));
        defaultBtn.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                String def = defaultTemplate();
                rawPreviewText.setText(def);
                normalizeRawContent("ecommerce_order_saga.saga", def);
            }
        });

        Button reparseBtn = new Button(container, SWT.PUSH);
        reparseBtn.setText("Normalize Pasted Text");
        reparseBtn.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                String raw = rawPreviewText.getText();
                if (raw != null && !raw.isBlank()) {
                    String name = filePathText.getText().isBlank() ? "pasted_workflow.txt" : filePathText.getText();
                    normalizeRawContent(name, raw);
                }
            }
        });

        Label rawLbl = new Label(container, SWT.NONE);
        rawLbl.setText("Source Saga Workflow (editable / pasteable):");
        rawLbl.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));

        rawPreviewText = new Text(container, SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.H_SCROLL);
        GridData rawGd = new GridData(SWT.FILL, SWT.FILL, true, true, 3, 1);
        rawGd.heightHint = 170;
        rawPreviewText.setLayoutData(rawGd);

        Label logLbl = new Label(container, SWT.NONE);
        logLbl.setText("Normalization and Extracted Activities:");
        logLbl.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));

        extractionLogText = new Text(container, SWT.BORDER | SWT.MULTI | SWT.READ_ONLY | SWT.V_SCROLL);
        GridData logGd = new GridData(SWT.FILL, SWT.FILL, true, false, 3, 1);
        logGd.heightHint = 110;
        extractionLogText.setLayoutData(logGd);

        // Pre-populate default so user can click Next immediately if desired
        String def = defaultTemplate();
        rawPreviewText.setText(def);
        normalizeRawContent("ecommerce_order_saga.saga", def);

        setControl(container);
    }

    private void loadAndNormalizeFile(String pathStr) {
        try {
            Path p = Path.of(pathStr);
            String raw = java.nio.file.Files.readString(p, java.nio.charset.StandardCharsets.UTF_8);
            rawPreviewText.setText(raw);
            normalizeRawContent(p.getFileName().toString(), raw);
        } catch (Exception ex) {
            setErrorMessage("Failed to read file: " + ex.getMessage());
            setPageComplete(false);
        }
    }

    private void normalizeRawContent(String fileName, String content) {
        try {
            lastResult = SagaCaseStudyImporter.importContent(fileName, content);
            formatLabel.setText(lastResult.detectedFormat.displayName);
            StringBuilder log = new StringBuilder();
            log.append(lastResult.notes).append("\n\n");
            for (int i = 0; i < lastResult.extractedSteps.size(); i++) {
                log.append("  ").append(i + 1).append(". ").append(lastResult.extractedSteps.get(i)).append('\n');
            }
            extractionLogText.setText(log.toString());
            setErrorMessage(null);
            setPageComplete(true);

            if (getWizard() instanceof SagaImportWizard wiz) {
                wiz.syncNormalizedSpecToEditorPage(lastResult.spec);
            }
        } catch (Exception ex) {
            setErrorMessage("Import/Normalization error: " + ex.getMessage());
            setPageComplete(false);
        }
    }

    public SagaSpec getNormalizedSpec() {
        return lastResult == null ? null : lastResult.spec;
    }

    private static String defaultTemplate() {
        return "# Saga Specification for Saga2Event-B\n"
                + "PREFIX = Saga\n"
                + "TITLE = E-Commerce Order Fulfillment Saga\n"
                + "PRIMARY_RESOURCE = INITIAL_FUNDS\n"
                + "PRIMARY_COST = ORDER_PRICE\n"
                + "SECONDARY_RESOURCE = INITIAL_STOCK\n"
                + "SECONDARY_COST = ORDER_QTY\n"
                + "INITIAL_PRIMARY = 100\n"
                + "INITIAL_SECONDARY = 10\n"
                + "ORDER_PRIMARY_COST = 30\n"
                + "ORDER_SECONDARY_COST = 2\n"
                + "MAX_PRIMARY_BOUND = 100\n"
                + "MAX_SECONDARY_BOUND = 10\n"
                + "MAX_RETRIES = 2\n"
                + "MAX_BG_TX = 2\n"
                + "MAX_DUP_MSGS = 2\n"
                + "# STEP index | service | kind | txEvent | compEvent | failOrRetryEvent | asyncFlag\n"
                + "STEP 1 | OrderService | COMPENSATABLE | T1_create_order | C1_cancel_order | fail_at_order | SYNC\n"
                + "STEP 2 | PaymentService | COMPENSATABLE | T2_process_payment | C2_refund_payment | fail_at_payment | ASYNC\n"
                + "STEP 3 | InventoryService | PIVOT | T3_reserve_inventory_pivot | - | fail_at_inventory | SYNC\n"
                + "STEP 4 | PaymentService | RETRIABLE | T4_capture_payment | - | retry_capture | SYNC\n"
                + "STEP 5 | ShippingService | RETRIABLE | T5_ship_order | - | retry_shipping | SYNC\n"
                + "STEP 6 | InventoryService | RETRIABLE | T6_finalize_inventory_commit | - | retry_finalize_inventory | SYNC\n";
    }
}
