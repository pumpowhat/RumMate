import { Inject, Injectable, NotFoundException } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { mkdir, open, readFile, rm } from 'node:fs/promises';
import { resolve } from 'node:path';
import type { EnvironmentVariables } from '../../config/env.validation.js';

@Injectable()
export class StorageService {
  private readonly directory: string;

  constructor(
    @Inject(ConfigService) config: ConfigService<EnvironmentVariables, true>,
  ) {
    this.directory = resolve(config.get('FILE_STORAGE_DIR', { infer: true }));
  }

  async write(key: string, bytes: Buffer) {
    await mkdir(this.directory, { recursive: true, mode: 0o700 });
    const handle = await open(resolve(this.directory, key), 'wx', 0o600);
    try {
      await handle.writeFile(bytes);
    } catch (error) {
      await handle.close();
      await this.remove(key);
      throw error;
    }
    await handle.close();
  }

  remove(key: string) {
    return rm(resolve(this.directory, key), { force: true });
  }

  async read(key: string) {
    try {
      const handle = await open(resolve(this.directory, key), 'r');
      return handle.createReadStream();
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code === 'ENOENT') {
        throw new NotFoundException('File not found');
      }
      throw error;
    }
  }

  async readBytes(key: string): Promise<Buffer> {
    try {
      return await readFile(resolve(this.directory, key));
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code === 'ENOENT') {
        throw new NotFoundException('File not found');
      }
      throw error;
    }
  }
}
