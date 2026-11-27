import { defineConfig } from 'drizzle-kit';

// Drizzle Kit runs outside Nest and loads `.env` from this folder itself.
export default defineConfig({
  dialect: 'postgresql',
  schema: './src/database/schema/index.ts',
  out: './drizzle',
  dbCredentials: { url: process.env.DATABASE_URL! },
  strict: true,
  verbose: true,
});
