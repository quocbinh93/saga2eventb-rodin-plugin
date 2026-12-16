package org.saga2eventb.rodin.core;

import org.eclipse.core.resources.ICommand;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IProjectDescription;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IWorkspace;
import org.eclipse.core.resources.IncrementalProjectBuilder;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.SubMonitor;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Creates a native Rodin Event-B project inside the active Rodin workspace, writes all
 * generated .buc/.bum/.saga/TestOracles files, triggers Rodin's full build pipeline
 * (Static Checker + POG + Auto-Prover), and collects proof obligation (PO) discharge
 * metrics directly from the generated .bps files.
 */
public final class RodinProjectCreator {

    public static final String RODIN_NATURE = "org.rodinp.core.rodinnature";
    public static final String RODIN_BUILDER = "org.rodinp.core.rodinbuilder";

    public static final class VerificationSummary {
        public final String projectName;
        public final int filesWritten;
        public final int totalPOs;
        public final int dischargedPOs;
        public final Map<String, int[]> perComponentPOs; // [total, discharged]

        public VerificationSummary(
                String projectName,
                int filesWritten,
                int totalPOs,
                int dischargedPOs,
                Map<String, int[]> perComponentPOs) {
            this.projectName = projectName;
            this.filesWritten = filesWritten;
            this.totalPOs = totalPOs;
            this.dischargedPOs = dischargedPOs;
            this.perComponentPOs = perComponentPOs;
        }

        public String formatReport() {
            StringBuilder sb = new StringBuilder();
            sb.append("Rodin Project: ").append(projectName).append('\n');
            sb.append("Generated Files: ").append(filesWritten).append(" (.buc, .bum, .saga, TestOracles.md)\n");
            sb.append("Proof Obligations: ").append(dischargedPOs).append(" / ").append(totalPOs);
            if (totalPOs > 0) {
                double pct = (100.0 * dischargedPOs) / totalPOs;
                sb.append(String.format(" (%.1f%% Auto-Discharged)", pct));
            } else {
                sb.append(" (Auto-build may still be running in Rodin background)");
            }
            sb.append("\n\nPer-Component Breakdown:\n");
            for (Map.Entry<String, int[]> e : perComponentPOs.entrySet()) {
                sb.append("  - ").append(e.getKey())
                        .append(": ").append(e.getValue()[1]).append(" / ").append(e.getValue()[0]).append(" discharged\n");
            }
            sb.append("\nNext Step: Right-click '").append(projectName)
                    .append("/").append(projectName.replaceAll("[^A-Za-z0-9_]", ""))
                    .append("' or '*_MC.bum' -> Start Animation / Model Checking (ProB).");
            return sb.toString();
        }
    }

    private RodinProjectCreator() {}

    public static VerificationSummary createAndVerifyProject(
            String projectName,
            SagaSpec spec,
            boolean overwriteExisting,
            boolean runAutoBuild,
            IProgressMonitor monitor) throws CoreException {

        SubMonitor sub = SubMonitor.convert(monitor, "Creating Rodin Event-B Project: " + projectName, 100);
        IWorkspace workspace = ResourcesPlugin.getWorkspace();
        IProject project = workspace.getRoot().getProject(projectName);

        if (project.exists()) {
            if (!overwriteExisting) {
                throw new IllegalStateException("Rodin project '" + projectName + "' already exists.");
            }
            if (!project.isOpen()) {
                project.open(sub.split(5));
            }
        } else {
            IProjectDescription desc = workspace.newProjectDescription(projectName);
            desc.setNatureIds(new String[] { RODIN_NATURE });
            ICommand cmd = desc.newCommand();
            cmd.setBuilderName(RODIN_BUILDER);
            desc.setBuildSpec(new ICommand[] { cmd });
            project.create(desc, sub.split(10));
            project.open(sub.split(5));
        }

        // Ensure Rodin nature is attached
        IProjectDescription desc = project.getDescription();
        boolean hasNature = false;
        for (String n : desc.getNatureIds()) {
            if (RODIN_NATURE.equals(n)) {
                hasNature = true;
                break;
            }
        }
        if (!hasNature) {
            String[] oldNatures = desc.getNatureIds();
            String[] newNatures = new String[oldNatures.length + 1];
            System.arraycopy(oldNatures, 0, newNatures, 0, oldNatures.length);
            newNatures[oldNatures.length] = RODIN_NATURE;
            desc.setNatureIds(newNatures);
            project.setDescription(desc, sub.split(5));
        }

        // Write generated native Rodin files (.buc, .bum, .saga, TestOracles.md)
        Map<String, String> files = RodinXmlEmitter.generateRodinFiles(spec);
        SubMonitor writeMon = sub.split(30);
        writeMon.setWorkRemaining(files.size());
        for (Map.Entry<String, String> entry : files.entrySet()) {
            IFile file = project.getFile(entry.getKey());
            byte[] bytes = entry.getValue().getBytes(StandardCharsets.UTF_8);
            try (InputStream is = new ByteArrayInputStream(bytes)) {
                if (file.exists()) {
                    file.setContents(is, true, true, writeMon.split(1));
                } else {
                    file.create(is, true, writeMon.split(1));
                }
            } catch (Exception ex) {
                if (ex instanceof CoreException ce) {
                    throw ce;
                }
                throw new RuntimeException("Failed writing " + entry.getKey(), ex);
            }
        }

        project.refreshLocal(IResource.DEPTH_INFINITE, sub.split(10));

        if (runAutoBuild) {
            project.build(IncrementalProjectBuilder.FULL_BUILD, sub.split(35));
            project.refreshLocal(IResource.DEPTH_INFINITE, sub.split(5));
        }

        return collectProofStatus(project, files.size());
    }

    /**
     * Reads Rodin's generated .bps (Proof Status) XML files in the project to summarize
     * how many Proof Obligations were automatically discharged by Rodin's Auto-Prover.
     */
    private static VerificationSummary collectProofStatus(IProject project, int filesWritten) throws CoreException {
        Map<String, int[]> perComp = new LinkedHashMap<>();
        int grandTotal = 0;
        int grandDischarged = 0;

        Pattern psTag = Pattern.compile("<org\\.eventb\\.core\\.psStatus\\b([^>]*)/?>");
        Pattern confAttr = Pattern.compile("org\\.eventb\\.core\\.confidence=\"(\\d+)\"");

        for (IResource res : project.members()) {
            if (res instanceof IFile file && file.getName().endsWith(".bps")) {
                String compName = file.getName().substring(0, file.getName().length() - 4);
                int total = 0;
                int discharged = 0;
                try (InputStream is = file.getContents()) {
                    String xml = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                    Matcher m = psTag.matcher(xml);
                    while (m.find()) {
                        total++;
                        Matcher cm = confAttr.matcher(m.group(1));
                        if (cm.find()) {
                            int conf = Integer.parseInt(cm.group(1));
                            // In Rodin, confidence == 1000 means discharged
                            if (conf >= 1000) {
                                discharged++;
                            }
                        }
                    }
                } catch (Exception ignored) {
                    // Skip unreadable .bps
                }
                perComp.put(compName, new int[] { total, discharged });
                grandTotal += total;
                grandDischarged += discharged;
            }
        }

        return new VerificationSummary(project.getName(), filesWritten, grandTotal, grandDischarged, perComp);
    }
}
