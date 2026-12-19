import { Global, Module } from '@nestjs/common';
import { FileUrlSigner } from './file-url-signer.js';

@Global()
@Module({
  providers: [FileUrlSigner],
  exports: [FileUrlSigner],
})
export class FileSigningModule {}
