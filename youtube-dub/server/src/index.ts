import fs from 'node:fs';
import path from 'node:path';
import express, { type NextFunction, type Request, type Response } from 'express';
import cors from 'cors';
import multer from 'multer';
import { config } from './config';
import { ensureDir } from './utils/fs';
import { AppError } from './utils/errors';
import jobsRouter from './routes/jobs';
import { startCacheCleaner } from './core/cache';

async function main(): Promise<void> {
  await ensureDir(config.dataDir);
  await ensureDir(config.cacheDir);
  await ensureDir(config.tmpDir);

  if (!config.groqApiKey) {
    console.warn('[env] Thiếu GROQ_API_KEY — chức năng nhận dạng audio sẽ báo lỗi.');
  }
  if (!config.geminiApiKey) {
    console.warn('[env] Thiếu GEMINI_API_KEY — chức năng dịch sẽ báo lỗi.');
  }

  const app = express();
  app.disable('x-powered-by');
  if (config.trustProxy) app.set('trust proxy', 1);
  app.use(cors());
  app.use(express.json({ limit: '1mb' }));

  app.get('/api/health', (_req, res) => {
    res.json({
      ok: true,
      groqConfigured: Boolean(config.groqApiKey),
      geminiConfigured: Boolean(config.geminiApiKey),
    });
  });

  app.use('/api/jobs', jobsRouter);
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
