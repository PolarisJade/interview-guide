package god.ig.infrastructure.file;

import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.BodyContentHandler;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;

@Slf4j
@Service
public class DocumentParseService {
    private static final int MAX_TEXT_LENGTH = 5 * 1024 * 1024;

    /**
     * 解析上传的文件，提取文本内容
     *
     * @param file 上传的文件（支持PDF、DOCX、DOC、TXT、MD等）
     * @return 提取的文本内容
     */
    public String parseContent(MultipartFile file) {
        String fileName = file.getOriginalFilename();
        log.info("开始解析文件: {}", fileName);

        //处理空文件
        if (file.isEmpty() || file.getSize() == 0) {
            log.warn("文件为空: {}", fileName);
            return "";
        }
        try {
            byte[] fileBytes = file.getBytes();
            ByteArrayInputStream inputStream = new ByteArrayInputStream(fileBytes);

            //自动检测解析器（能自动识别PDF/DOCX/TXT）
            AutoDetectParser parser = new AutoDetectParser();

            //内容处理器，收集正文，限制最大5MB
            BodyContentHandler handler = new BodyContentHandler(MAX_TEXT_LENGTH);

            //元数据对象
            Metadata metadata = new Metadata();

            //解析上下文
            ParseContext context = new ParseContext();

            //执行解析
            parser.parse(inputStream, handler, metadata, context);

            //拿到解析出的文本
            String content = handler.toString();
            log.info("文件解析成功，提取文本长度：{} 字符", content.length());
            return content;
        }catch (Exception e) {
            log.error("文件解析失败: {}", e.getMessage());
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "文件解析失败");
        }
    }
}
