import fs from 'node:fs';
import path from 'node:path';
import express, { type NextFunction, type Request, type Response } from 'express';
import cors from 'cors';
import multer from 'multer';
import { config } from './config';
import { ensureDir } from './utils/fs';
import { AppError } from './utils/errors';
import jobsRouter from './routes/jobs';
import platformsRouter from './routes/platforms';
import { PROVIDERS } from './providers/index';
import { startCacheCleaner } from './core/cache';
import {
  activeTranslateProvider,
  translateProviderReady,
} from './services/translate';
import {
  activeSttProvider,
  localWhisperAvailable,
  sttProviderReady,
} from './services/stt';

async function main(): Promise<void> {
  await ensureDir(config.dataDir);
  await ensureDir(config.cacheDir);
  await ensureDir(config.tmpDir);

  const translateProvider = activeTranslateProvider();
  if (translateProvider === 'gemini') {
    if (!config.geminiApiKey) {
      console.warn(
        '[env] Đang đặt TRANSLATE_PROVIDER=gemini nhưng thiếu GEMINI_API_KEY — chức năng dịch sẽ báo lỗi.',
      );
    } else {
      console.log('[env] Dịch: Gemini (có API key).');
    }
  } else {
    console.log('[env] Dịch: Google Translate miễn phí (không cần API key).');
  }

  const sttProvider = activeSttProvider();
  if (sttProvider === 'groq') {
    if (!config.groqApiKey) {
      console.warn(
        '[env] Đang đặt STT_PROVIDER=groq nhưng thiếu GROQ_API_KEY — chức năng nhận dạng audio sẽ báo lỗi.',
      );
    } else {
      console.log('[env] Nhận dạng audio: Groq Whisper (có API key).');
    }
  } else if (localWhisperAvailable()) {
    console.log(
      `[env] Nhận dạng audio: Whisper cục bộ (${config.localWhisperModel}, ${config.localWhisperThreads} luồng).`,
    );
  } else {
    console.warn(
      `[env] Chưa có Whisper cục bộ (${config.localWhisperBin} / ${config.localWhisperModel}) — video không có phụ đề sẽ báo lỗi. Chạy "bash server/scripts/setup-local-whisper.sh" hoặc điền GROQ_API_KEY.`,
    );
  }

  const app = express();
  app.disable('x-powered-by');
  if (config.trustProxy) app.set('trust proxy', 1);
  app.use(cors());
  app.use(express.json({ limit: '1mb' }));
  // Log mọi request API để chẩn đoán phía client (app Android có gọi xuống server không,
  // tải đoạn audio có thành công không). User-Agent giúp phân biệt app với curl/trình duyệt.
  app.use((req, res, next) => {
    if (!req.path.startsWith('/api/')) {
      next();
      return;
    }
    const startedAt = Date.now();
    res.on('finish', () => {
      const ua = String(req.headers['user-agent'] ?? '').slice(0, 60);
      console.log(
        `[http] ${new Date().toISOString()} ${req.method} ${req.originalUrl} -> ${res.statusCode} (${Date.now() - startedAt}ms) ua="${ua}"`,
      );
    });
    next();
  });

  app.get('/api/health', (_req, res) => {
    res.json({
      ok: true,
      groqConfigured: Boolean(config.groqApiKey),
      geminiConfigured: Boolean(config.geminiApiKey),
      translateProvider: activeTranslateProvider(),
      sttProvider: activeSttProvider(),
      translateConfigured: translateProviderReady(),
      sttConfigured: sttProviderReady(),
      localWhisperConfigured: localWhisperAvailable(),
      platforms: PROVIDERS.map((provider) => provider.id),
    });
  });

  app.use('/api/jobs', jobsRouter);
  app.use('/api/platforms', platformsRouter);
  app.use('/api', (_req, res) => {
    res.status(404).json({ error: 'Không tìm thấy API.' });
  });

  const indexFile = path.join(config.clientDir, 'index.html');
  if (fs.existsSync(indexFile)) {
    app.use(
      express.static(config.clientDir, {
        index: false,
        maxAge: '1h',
      }),
    );
    app.get('*', (req, res, next) => {
      if (req.path.startsWith('/api/')) {
        next();
        return;
      }
      res.setHeader('Cache-Control', 'no-cache');
      res.sendFile(indexFile);
    });
  } else {
    app.get('/', (_req, res) => {
      res
        .status(200)
        .type('text/plain; charset=utf-8')
        .send('Client chưa build. Chạy "pnpm build" hoặc dùng "pnpm dev" để phát triển giao diện.');
    });
  }

  app.use((err: unknown, _req: Request, res: Response, next: NextFunction) => {
    if (res.headersSent) {
      next(err);
      return;
    }
    if (err instanceof multer.MulterError) {
      if (err.code === 'LIMIT_FILE_SIZE') {
        res.status(413).json({
          error: `File quá lớn. Giới hạn hiện tại là ${config.maxUploadMb}MB (đổi MAX_UPLOAD_MB trong .env nếu cần).`,
        });
        return;
      }
      res.status(400).json({ error: `Tải file lên thất bại: ${err.message}` });
      return;
    }
    if (err instanceof AppError) {
      res.status(err.status).json({ error: err.message });
      return;
    }
    if (err instanceof SyntaxError && 'body' in err) {
      res.status(400).json({ error: 'Dữ liệu gửi lên không phải JSON hợp lệ.' });
      return;
    }
    console.error('[server] lỗi:', err);
    res.status(500).json({ error: 'Máy chủ gặp lỗi. Vui lòng thử lại.' });
  });

  const server = app.listen(config.port, '0.0.0.0', () => {
    console.log(`[server] đang chạy tại http://localhost:${config.port}`);
    console.log(
      `[server] giới hạn request song song: ${config.requestConcurrency}, cache: ${config.cacheDir}`,
    );
    if (!fs.existsSync(config.clientDir)) {
      console.log('[server] client/dist chưa có — hãy chạy pnpm build.');
    }
  });

  server.on('error', (error) => {
    console.error(`[server] không mở được cổng ${config.port}: ${error.message}`);
    process.exitCode = 1;
  });

  const stopCleaner = startCacheCleaner();

  let stopping = false;
  const shutdown = () => {
    if (stopping) return;
    stopping = true;
    stopCleaner();
    server.close(() => process.exit(0));
    setTimeout(() => process.exit(0), 3000).unref();
  };
  process.on('SIGINT', shutdown);
  process.on('SIGTERM', shutdown);
}

process.on('unhandledRejection', (reason) => {
  console.error('[server] unhandledRejection:', reason);
});

main().catch((error) => {
  console.error('[server] khởi động thất bại:', error);
  process.exit(1);
});
