// Validates a pull request against the team rules (see CONTRIBUTING.md).
// Usage: node check-pr.mjs [event.json]   (defaults to $GITHUB_EVENT_PATH)
import { readFileSync } from 'node:fs';

const eventPath = process.argv[2] ?? process.env.GITHUB_EVENT_PATH;
const pr = JSON.parse(readFileSync(eventPath, 'utf8')).pull_request;

const BRANCH_TYPES = ['feat', 'fix', 'refactor', 'docs', 'test', 'chore', 'ci'];
const BRANCH_RE = new RegExp(`^(${BRANCH_TYPES.join('|')})/[a-z0-9][a-z0-9._-]*$`);

const errors = [];

if (!BRANCH_RE.test(pr.head.ref)) {
  errors.push(
    `Branch "${pr.head.ref}" must look like <type>/<short-name> in lowercase kebab-case, ` +
      `type one of: ${BRANCH_TYPES.join(', ')} (e.g. feat/receipt-ocr).`,
  );
}

const body = (pr.body ?? '').replace(/<!--[\s\S]*?-->/g, '');

function section(title) {
  const re = new RegExp(`^##\\s+${title}[^\\n]*\\n([\\s\\S]*?)(?=^##\\s|(?![\\s\\S]))`, 'm');
  return body.match(re)?.[1].trim() ?? null;
}

for (const title of ['What', 'Why']) {
  const content = section(title);
  if (content === null) errors.push(`Missing section "## ${title}" (use the PR template).`);
  else if (content.length < 10) errors.push(`Section "## ${title}" is empty, describe it in a sentence or two.`);
}

const tested = section('How was it tested');
if (tested === null) errors.push('Missing section "## How was it tested?" (use the PR template).');
else if (!/^\s*-\s*\[[xX]\]/m.test(tested)) errors.push('Tick at least one box in "## How was it tested?".');

if (errors.length) {
  console.error('PR does not follow the team rules:\n');
  for (const e of errors) console.error(`  ✗ ${e}`);
  console.error('\nEdit the PR title/description; this check re-runs automatically.');
  process.exit(1);
}
console.log('✓ Branch name and PR description look good.');
