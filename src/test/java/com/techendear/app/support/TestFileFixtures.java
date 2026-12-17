package com.techendear.app.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

public final class TestFileFixtures {

    public static final String SAMPLE_RESUME_TEXT =
            """
            Jane Doe
            Senior Backend Engineer
            jane.doe@example.com | +1 555 010 1234 | linkedin.com/in/janedoe

            Summary
            Backend engineer with 7 years building high-throughput Java and Spring Boot services.

            Experience
            Acme Payments - Senior Backend Engineer (2021 - Present)
            - Reduced p99 checkout latency from 850ms to 140ms by introducing Redis caching for 3M daily requests
            - Led migration of 12 services to Spring Boot on Kubernetes, cutting deploy time by 70%
            - Responsible for various projects in a fast-paced environment

            Skills
            Java, Spring Boot, Kafka, Redis, MongoDB, PostgreSQL, Docker, Kubernetes, AWS

            Education
            B.Tech Computer Science - State University (2018)
            """;

    private TestFileFixtures() {}

    public static byte[] createPdf(String... lines) throws IOException {
        try (PDDocument doc = new PDDocument();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            if (lines != null && lines.length > 0) {
                try (PDPageContentStream stream = new PDPageContentStream(doc, page)) {
                    stream.beginText();
                    stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                    stream.setLeading(14.5f);
                    stream.newLineAtOffset(50, 720);
                    for (String line : lines) {
                        stream.showText(line);
                        stream.newLine();
                    }
                    stream.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    public static byte[] createDocx(String bodyText) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
                ZipOutputStream zos = new ZipOutputStream(out)) {
            writeEntry(
                    zos,
                    "[Content_Types].xml",
                    """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Default Extension="xml" ContentType="application/xml"/>
                      <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
                    </Types>
                    """);
            writeEntry(
                    zos,
                    "_rels/.rels",
                    """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
                    </Relationships>
                    """);
            String escaped =
                    bodyText.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            writeEntry(
                    zos,
                    "word/document.xml",
                    """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                      <w:body>
                        <w:p><w:r><w:t>%s</w:t></w:r></w:p>
                      </w:body>
                    </w:document>
                    """
                            .formatted(escaped));
            zos.finish();
            return out.toByteArray();
        }
    }

    public static byte[] createPlainZip(int entryCount) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
                ZipOutputStream zos = new ZipOutputStream(out)) {
            for (int i = 0; i < entryCount; i++) {
                writeEntry(zos, "entry-" + i + ".txt", "content-" + i);
            }
            zos.finish();
            return out.toByteArray();
        }
    }

    private static void writeEntry(ZipOutputStream zos, String name, String content)
            throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
