import { config } from '../config';
import { createLimiter } from '../utils/retry';

// Giới hạn tổng số request đồng thời tới Gemini, Groq và Edge-TTS.
export const apiLimiter = createLimiter(config.requestConcurrency);
