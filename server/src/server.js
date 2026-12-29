// OLChat API entry point:  node src/server.js   (configure through environment variables, see .env.example)
import { loadConfig } from './config.js';
import { createRepository } from './db/index.js';
import { buildApp } from './app.js';

export async function start(env = process.env) {
  const config = loadConfig(env);
  const repository = await createRepository(config);
  const app = await buildApp({ config, repository, logger: config.env === 'production' ? { level: env.LOG_LEVEL ?? 'info' } : false });
  const close = async () => {
    try { await app.close(); } finally { await repository.close(); }
  };
  process.once('SIGINT', () => { close().finally(() => process.exit(0)); });
  process.once('SIGTERM', () => { close().finally(() => process.exit(0)); });
  await app.listen({ host: config.host, port: config.port });
  app.log.info?.(`OLChat API listening on http://${config.host}:${config.port}${config.basePath} (${config.mode})`);
  return { app, repository, config, close };
}

if (import.meta.url === `file://${process.argv[1]}`) {
  start().catch((err) => { console.error('Failed to start OLChat API:', err); process.exit(1); });
}
