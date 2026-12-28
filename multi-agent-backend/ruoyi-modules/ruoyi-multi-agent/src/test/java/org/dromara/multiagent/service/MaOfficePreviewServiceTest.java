package org.dromara.multiagent.service;

import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;

class MaOfficePreviewServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void recognizesSupportedOfficeExtensions() {
        MaOfficePreviewService service = new MaOfficePreviewService();
        assertThat(service.isSupportedFileName("测试PPT.pptx")).isTrue();
        assertThat(service.isSupportedFileName("deck.PPT")).isTrue();
        assertThat(service.isSupportedFileName("report.docx")).isTrue();
        assertThat(service.isSupportedFileName("legacy.doc")).isTrue();
        assertThat(service.isSupportedFileName("data.xlsx")).isTrue();
        assertThat(service.isSupportedFileName("old.xls")).isTrue();
        assertThat(service.isSupportedFileName("photo.png")).isFalse();
        assertThat(service.isSupportedFileName("doc.pdf")).isFalse();
        assertThat(service.isSupportedFileName("run.sh")).isFalse();
    }

    @Test
    void buildsIsolatedDockerCommandWhenDockerImageConfigured() throws Exception {
        MaOfficePreviewService service = new MaOfficePreviewService();
        Path workDir = tempDir.resolve("lo-work");
        Files.createDirectories(workDir);
        Path sourceFile = workDir.resolve("source.pptx");
        List<String> cmd = service.buildCommand(workDir, sourceFile, "pptx", "multi-agent-sandbox:latest", null);

        assertThat(cmd).contains("docker", "run", "--rm", "--network=none", "multi-agent-sandbox:latest");
        assertThat(cmd.getLast()).contains("soffice --headless")
            .contains("/convert/source.pptx")
            .contains("chmod 666 /convert/source.pdf");
    }

    @Test
    void returnsValidCachedPdfWithoutReconverting() throws Exception {
        MaOfficePreviewService service = new MaOfficePreviewService();
        ReflectionTestUtils.setField(service, "cacheDir", tempDir.toString());
        String identity = "1001|oss://minio/multi-agent/u1/s1/output/test.pptx|4096|test.pptx";
        String key = HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8))
        );
        Path cached = tempDir.resolve(key + ".pdf");
        Files.writeString(cached, "%PDF-1.7\n%mock-cached-pdf-content", StandardCharsets.US_ASCII);

        AtomicInteger sourceReads = new AtomicInteger();
        Path result = service.getOrConvertPdf(identity, "test.pptx", out -> {
            sourceReads.incrementAndGet();
            out.write("ignored".getBytes(StandardCharsets.UTF_8));
        });

        assertThat(result).isEqualTo(cached);
        assertThat(sourceReads.get()).isZero();
    }

    @Test
    void rejectsUnsupportedExtensionAndDisabledPreview() {
        MaOfficePreviewService service = new MaOfficePreviewService();
        ReflectionTestUtils.setField(service, "cacheDir", tempDir.toString());

        assertThatThrownBy(() -> service.getOrConvertPdf("id", "script.py", out -> {}))
            .isInstanceOf(ServiceException.class)
            .extracting("code").isEqualTo(400);

        ReflectionTestUtils.setField(service, "enabled", false);
        assertThatThrownBy(() -> service.getOrConvertPdf("id", "deck.pptx", out -> {}))
            .isInstanceOf(ServiceException.class)
            .extracting("code").isEqualTo(501);
    }
}
