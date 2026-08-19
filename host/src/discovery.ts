import { createSocket, type Socket } from 'node:dgram';
import { networkInterfaces } from 'node:os';
import { createLogger } from './logger.js';
import type { HostConfig } from './config.js';
import { PROTOCOL_VERSION } from './protocol.js';

const log = createLogger('discovery');

const PROBE = 'COLTDECK-DISCOVER-V1';

/**
 * Tiny UDP responder so the phone can find this machine on Wi-Fi without the
 * user typing an IP. USB mode does not need it - that path is always
 * 127.0.0.1 - so it stays off unless config.discovery is enabled.
 *
 * The reply deliberately omits the pairing token: discovery tells you where a
 * host is, not how to command it.
 */
export class DiscoveryResponder {
  private socket: Socket | null = null;

  constructor(private readonly cfg: HostConfig) {}

  start(): void {
    if (!this.cfg.discovery) return;
    const socket = createSocket({ type: 'udp4', reuseAddr: true });
    this.socket = socket;

    socket.on('error', (err) => {
      log.warn('discovery socket error:', err.message);
      socket.close();
      this.socket = null;
    });

    socket.on('message', (msg, rinfo) => {
      if (msg.toString('utf8').trim() !== PROBE) return;
      const reply = Buffer.from(
        JSON.stringify({
          service: 'coltdeck',
          hostId: this.cfg.hostId,
          hostName: this.cfg.hostName,
          os: process.platform,
          port: this.cfg.port,
          protocol: PROTOCOL_VERSION,
          addresses: localAddresses(),
        }),
      );
      socket.send(reply, rinfo.port, rinfo.address, (err) => {
        if (err) log.debug('discovery reply failed:', err.message);
      });
    });

    socket.bind(this.cfg.discoveryPort, () => {
      socket.setBroadcast(true);
      log.info(`LAN discovery listening on udp/${this.cfg.discoveryPort}`);
    });
    socket.unref();
  }

  stop(): void {
    this.socket?.close();
    this.socket = null;
  }
}

export function localAddresses(): string[] {
  const out: string[] = [];
  for (const addrs of Object.values(networkInterfaces())) {
    for (const a of addrs ?? []) {
      if (a.family === 'IPv4' && !a.internal) out.push(a.address);
    }
  }
  return out;
}
