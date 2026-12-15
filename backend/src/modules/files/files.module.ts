import { Module } from '@nestjs/common';
import { MembersModule } from '../members/members.module.js';
import { FilesCleanupService } from './files-cleanup.service.js';
import { FilesController } from './files.controller.js';
import { FilesService } from './files.service.js';
import { StorageService } from './storage.service.js';

@Module({
  imports: [MembersModule],
  controllers: [FilesController],
  providers: [FilesService, StorageService, FilesCleanupService],
  exports: [StorageService],
})
export class FilesModule {}
