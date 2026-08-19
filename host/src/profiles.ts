import { existsSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createLogger } from './logger.js';
import { profilesDir } from './config.js';
import type { Profile } from './protocol.js';

const log = createLogger('profiles');

const HERE = dirname(fileURLToPath(import.meta.url));
/** dist/profiles.js -> ../profiles (shipped defaults) */
const BUNDLED_DIR = join(HERE, '..', 'profiles');

function safeName(id: string): string {
  return id.replace(/[^a-zA-Z0-9._-]/g, '_');
}

/**
 * Profiles live as one JSON file per profile under the config directory.
 * On first run the bundled defaults are copied in so the deck is usable
 * immediately; after that the user's copies win and are never overwritten.
 */
export class ProfileStore {
  private profiles = new Map<string, Profile>();
  private activeId = '';

  load(): void {
    const dir = profilesDir();
    mkdirSync(dir, { recursive: true });

    if (readdirSync(dir).filter((f) => f.endsWith('.json')).length === 0) {
      this.seedDefaults(dir);
    }

    this.profiles.clear();
    for (const file of readdirSync(dir)) {
      if (!file.endsWith('.json')) continue;
      const full = join(dir, file);
      try {
        const parsed = JSON.parse(readFileSync(full, 'utf8')) as Profile;
        if (!parsed.id || !Array.isArray(parsed.pages)) {
          log.warn(`skipping ${file}: missing id or pages`);
          continue;
        }
        this.profiles.set(parsed.id, normalise(parsed));
      } catch (err) {
        log.error(`failed to read ${file}:`, err);
      }
    }

    if (this.profiles.size === 0) {
      const fallback = emptyProfile();
      this.profiles.set(fallback.id, fallback);
      this.save(fallback);
    }

    const preferred = this.pickForThisHost();
    this.activeId = preferred;
    log.info(`loaded ${this.profiles.size} profile(s); active "${this.get(preferred)?.name ?? preferred}"`);
  }

  private seedDefaults(dir: string): void {
    if (!existsSync(BUNDLED_DIR)) return;
    for (const file of readdirSync(BUNDLED_DIR)) {
      if (!file.endsWith('.json')) continue;
      const target = join(dir, file);
      if (existsSync(target)) continue;
      writeFileSync(target, readFileSync(join(BUNDLED_DIR, file)));
      log.info(`seeded default profile ${file}`);
    }
  }

  private pickForThisHost(): string {
    const os = process.platform;
    for (const p of this.profiles.values()) {
      if (p.match?.os && p.match.os === os) return p.id;
    }
    return [...this.profiles.keys()][0] ?? '';
  }

  list(): Profile[] {
    return [...this.profiles.values()];
  }

  get(id: string): Profile | undefined {
    return this.profiles.get(id);
  }

  get activeProfileId(): string {
    return this.activeId;
  }

  activate(id: string): boolean {
    if (!this.profiles.has(id)) return false;
    this.activeId = id;
    return true;
  }

  /** Last-write-wins on `rev`. Returns the stored profile. */
  save(profile: Profile): Profile {
    const existing = this.profiles.get(profile.id);
    if (existing && existing.rev > profile.rev) {
      log.warn(`ignoring stale write for "${profile.id}" (rev ${profile.rev} < ${existing.rev})`);
      return existing;
    }
    const stored = normalise({ ...profile, rev: Math.max(profile.rev ?? 0, (existing?.rev ?? 0) + 1) });
    this.profiles.set(stored.id, stored);
    mkdirSync(profilesDir(), { recursive: true });
    writeFileSync(join(profilesDir(), `${safeName(stored.id)}.json`), JSON.stringify(stored, null, 2) + '\n');
    log.info(`saved profile "${stored.name}" (rev ${stored.rev})`);
    return stored;
  }
}

function normalise(p: Profile): Profile {
  return {
    ...p,
    rev: p.rev ?? 1,
    pages: p.pages.map((page) => ({
      ...page,
      rows: page.rows > 0 ? page.rows : 3,
      cols: page.cols > 0 ? page.cols : 4,
      buttons: (page.buttons ?? []).filter((b) => b && b.id),
    })),
  };
}

function emptyProfile(): Profile {
  return {
    id: 'default',
    name: 'Default',
    rev: 1,
    pages: [{ id: 'main', name: 'Main', rows: 3, cols: 4, buttons: [] }],
  };
}
