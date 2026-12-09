package dev.kirothon.resume.resume;

import dev.kirothon.resume.pdf.MaskRegionFinder;
import dev.kirothon.resume.pdf.PageRenderer;
import dev.kirothon.resume.pdf.PdfIngestor;
import dev.kirothon.resume.pdf.PdfTypes.ImageBox;
import dev.kirothon.resume.pdf.PdfTypes.IngestResult;
import dev.kirothon.resume.pdf.PdfTypes.MaskRegion;
import dev.kirothon.resume.pdf.PdfTypes.PageSize;
import dev.kirothon.resume.pdf.PdfTypes.MaskPlan;
import dev.kirothon.resume.pdf.PdfTypes.PdfRejectedException;
import dev.kirothon.resume.pdf.PdfTypes.RenderResult;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 추출 → 마스킹 영역 계산 → 렌더링을 단일 스레드 ExecutorService에서 제한 시간 안에 실행한다(요구사항 2.9). */
@Component
public class PdfProcessor {
    /** textless: 텍스트 레이어가 없어 자동 마스킹을 못 한 PDF(13.5). */
    public record Processed(IngestResult ingest, MaskPlan plan, RenderResult render, boolean textless) {
    }

    /** 스캔본에서 이 비율 이상 페이지를 덮는 이미지는 페이지 자체로 보고 자동으로 가리지 않는다. */
    static final double SCAN_IMAGE_COVERAGE = 0.8;

    private final PdfIngestor ingestor;
    private final MaskRegionFinder finder;
    private final PageRenderer renderer;
    private final long timeoutMillis;
    private final ThreadPoolExecutor executor;

    public PdfProcessor(PdfIngestor ingestor, MaskRegionFinder finder, PageRenderer renderer,
                        @Value("${app.pdf.timeout-millis:20000}") long timeoutMillis,
                        @Value("${app.pdf.threads:2}") int threads,
                        @Value("${app.pdf.queue:2}") int queue) {
        this.executor = new ThreadPoolExecutor(threads, threads, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queue), r -> {
                    Thread t = new Thread(r, "pdf-processor");
                    t.setDaemon(true);
                    return t;
                });
        this.ingestor = ingestor;
        this.finder = finder;
        this.renderer = renderer;
        this.timeoutMillis = timeoutMillis;
    }

    /** 렌더링까지 한다. */
    public Processed process(byte[] pdf, List<String> terms) {
        return run(pdf, terms, List.of(), true);
    }

    /** 자동 영역에 수동 영역(포인트)을 더해 렌더링한다(13.1). plan에는 자동 영역만 들어 있다. */
    public Processed process(byte[] pdf, List<String> terms, List<MaskRegion> manual) {
        return run(pdf, terms, manual, true);
    }

    /** 렌더링 없이 추출과 영역 계산만 한다(게시 검증용). */
    public Processed analyze(byte[] pdf, List<String> terms) {
        return run(pdf, terms, List.of(), false);
    }

    private static List<ImageBox> maskableImages(IngestResult ingest, boolean textless) {
        if (!textless) {
            return ingest.images();
        }
        List<ImageBox> out = new ArrayList<>();
        for (ImageBox img : ingest.images()) {
            PageSize page = ingest.pages().get(img.page() - 1);
            double pageArea = (double) page.width() * page.height();
            double x0 = Math.max(0, img.box().x());
            double y0 = Math.max(0, img.box().y());
            double x1 = Math.min(page.width(), img.box().x() + img.box().width());
            double y1 = Math.min(page.height(), img.box().y() + img.box().height());
            double visible = Math.max(0, x1 - x0) * Math.max(0, y1 - y0);
            if (visible < pageArea * SCAN_IMAGE_COVERAGE) {
                out.add(img);
            }
        }
        return out;
    }

    private Processed run(byte[] pdf, List<String> terms, List<MaskRegion> manual, boolean render) {
        Future<Processed> future;
        try {
            future = executor.submit(() -> {
                IngestResult ingest = ingestor.ingest(pdf, true);
                boolean textless = PdfIngestor.isTextless(ingest.lines());
                MaskPlan plan = finder.find(ingest.lines(), maskableImages(ingest, textless), terms);
                RenderResult rendered = null;
                if (render) {
                    List<MaskRegion> all = new ArrayList<>(plan.regions());
                    all.addAll(manual);
                    rendered = renderer.render(pdf, all);
                }
                return new Processed(ingest, plan, rendered, textless);
            });
        } catch (RejectedExecutionException e) {
            throw new PdfRejectedException(503, "PDF_BUSY", "PDF 처리 요청이 많습니다. 잠시 후 다시 시도하세요.");
        }
        try {
            return future.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw tooComplex();
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw tooComplex();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof PdfRejectedException rejected) {
                throw rejected;
            }
            if (cause instanceof OutOfMemoryError) {
                throw tooComplex();
            }
            throw new PdfRejectedException(422, "PDF_PARSE_FAILED", "PDF를 해석할 수 없습니다.");
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    private static PdfRejectedException tooComplex() {
        return new PdfRejectedException(422, "PDF_TOO_COMPLEX", "PDF가 너무 복잡해 20초 안에 처리하지 못했습니다.");
    }
}
