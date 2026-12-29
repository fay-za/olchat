import { MemoryRepository } from './memory.js';
import { MySqlRepository, createMysqlPool } from './mysql.js';

export async function createRepository(config) {
  if (config.mode === 'mysql') return new MySqlRepository(createMysqlPool(config.db));
  return new MemoryRepository();
}
