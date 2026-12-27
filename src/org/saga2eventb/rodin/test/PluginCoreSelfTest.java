package org.saga2eventb.rodin.test;

import org.saga2eventb.rodin.core.RodinXmlEmitter;
import org.saga2eventb.rodin.core.SagaCaseStudyImporter;
import org.saga2eventb.rodin.core.SagaSpec;
import org.w3c.dom.Document;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Automated end-to-end self-test for the generalized N-step + Discrete Timeout
 * Saga2Event-B Rodin Plugin (v1.1).
 */
public final class PluginCoreSelfTest {

    public static void main(String[] args) throws Exception {
        Path repoCrawled = Path.of("artifacts", "benchmarks", "crawled_sources");
        Path crawledDir = args.length > 0
                ? Path.of(args[0])
                : (Files.isDirectory(repoCrawled) ? repoCrawled : Path.of("..", "tool_saga2eventb", "examples", "crawled_sources"));

        List<String> testFiles = List.of(
                "apache_seata_reduce_inventory_balance.json",
                "aws_step_functions_saga_pattern.asl.yaml",
                "camunda_trip_booking.bpmn",
                "camunda_TripBookingSaga.java",
                "ftgo_eventuate_CreateOrderSaga.java",
                "orkes_conductor_cab_booking.json",
                "temporal_money_transfer_AccountTransferWorkflowImpl.java"
        );

        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        DocumentBuilder db = dbf.newDocumentBuilder();

        int totalXmlValidated = 0;
        for (String name : testFiles) {
            Path f = crawledDir.resolve(name);
            if (!Files.exists(f)) {
                throw new IllegalStateException("Missing crawled test file: " + f.toAbsolutePath());
            }
            SagaCaseStudyImporter.ImportResult res = SagaCaseStudyImporter.importFile(f);
            totalXmlValidated += validateRodinXml(db, res.spec, name, res.detectedFormat.name());
        }

        // Test new v1.1 formats: CNCF Serverless Workflow, DTM, MicroProfile LRA
        String cncfSw = """
                {
                  "id": "order_fulfillment_sw",
                  "specVersion": "0.8",
                  "states": [
                    { "name": "reserveStock", "compensatedBy": "releaseStock" },
                    { "name": "processPayment", "compensatedBy": "refundPayment" },
                    { "name": "confirmOrder", "compensatedBy": "cancelOrder" },
                    { "name": "shipOrder", "compensatedBy": "none" }
                  ],
                  "timeout": "PT30S"
                }
                """;
        SagaCaseStudyImporter.ImportResult swRes = SagaCaseStudyImporter.importContent("order.sw.json", cncfSw);
        totalXmlValidated += validateRodinXml(db, swRes.spec, "order.sw.json", swRes.detectedFormat.name());

        String dtmGo = """
                saga := dtmcli.NewSaga(dtmServer, gid).
                    Add(busi+"/TransOut", busi+"/TransOutCompensate", req).
                    Add(busi+"/FreezeQuota", busi+"/UnfreezeQuota", req).
                    Add(busi+"/TransIn", busi+"/TransInCompensate", req).
                    Add(busi+"/AuditLog", busi+"/AuditCompensate", req)
                """;
        SagaCaseStudyImporter.ImportResult dtmRes = SagaCaseStudyImporter.importContent("dtm_transfer.go", dtmGo);
        totalXmlValidated += validateRodinXml(db, dtmRes.spec, "dtm_transfer.go", dtmRes.detectedFormat.name());

        String lraJava = """
                public class TripResource {
                    @LRA public void reserveFlight() {}
                    @LRA public void reserveHotel() {}
                    @LRA public void authorizePayment() {}
                    @LRA public void issueTicket() {}
                    @Compensate public void compensate() {}
                }
                """;
        SagaCaseStudyImporter.ImportResult lraRes = SagaCaseStudyImporter.importContent("TripResource.java", lraJava);
        totalXmlValidated += validateRodinXml(db, lraRes.spec, "TripResource.java", lraRes.detectedFormat.name());

        // Validate .project XML
        String dotProj = RodinXmlEmitter.generateDotProjectXml("TestRodinSaga");
        db.parse(new ByteArrayInputStream(dotProj.getBytes(StandardCharsets.UTF_8)));

        System.out.println("=========================================================================");
        System.out.println("ALL 10 GENERAL N-STEP + TIMEOUT CASE STUDIES PASSED! Validated " + totalXmlValidated + " native Rodin .buc/.bum XML files.");
    }

    private static int validateRodinXml(DocumentBuilder db, SagaSpec spec, String label, String fmt) throws Exception {
        Map<String, String> rodinFiles = RodinXmlEmitter.generateRodinFiles(spec);
        int bucCount = 0;
        int bumCount = 0;
        for (Map.Entry<String, String> entry : rodinFiles.entrySet()) {
            String outName = entry.getKey();
            if (outName.endsWith(".buc") || outName.endsWith(".bum")) {
                Document doc = db.parse(new ByteArrayInputStream(entry.getValue().getBytes(StandardCharsets.UTF_8)));
                String rootTag = doc.getDocumentElement().getTagName();
                if (outName.endsWith(".buc") && !"org.eventb.core.contextFile".equals(rootTag)) {
                    throw new AssertionError("Invalid .buc root tag: " + rootTag);
                }
                if (outName.endsWith(".bum") && !"org.eventb.core.machineFile".equals(rootTag)) {
                    throw new AssertionError("Invalid .bum root tag: " + rootTag);
                }
                if (outName.endsWith(".buc")) bucCount++;
                if (outName.endsWith(".bum")) bumCount++;
            }
        }
        if (bucCount != 2 || bumCount != 5) {
            throw new AssertionError("Expected 2 .buc and 5 .bum files for " + label);
        }
        System.out.printf("PASS %-48s | %-25s | N=%d (k=%d,p=%d,m=%d,to=%d,par=%s) | .buc=%d .bum=%d%n",
                label, fmt, spec.steps.size(), spec.compensatableCount(), spec.pivotIndex(),
                spec.retriableCount(), spec.maxTimeout, spec.hasParallelFork(), bucCount, bumCount);
        return bucCount + bumCount;
    }
}
