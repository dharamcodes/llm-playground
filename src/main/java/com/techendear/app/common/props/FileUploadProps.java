package com.techendear.app.common.props;

import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.upload")
public class FileUploadProps {

    private long maxSizeBytes = 5_242_880L;

    private int maxPages = 15;

    private int maxExtractedChars = 40_000;

    private List<String> allowedFormats = List.of("PDF", "DOCX", "TXT");
}
