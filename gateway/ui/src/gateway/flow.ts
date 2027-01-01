import type { Trend } from './history';
import type { GatewayStatus, Problem } from './types';

/** Pending messages that are not just the ones on their way. */
export const BACKLOG = 100;

export interface Verdict {
  tone: 'ok' | 'warn' | 'alarm';
  title: string;
  detail: string;
}

const count = (n: number) => n.toLocaleString('es-ES');
const pending = (n: number) => (n === 1 ? '1 mensaje pendiente' : `${count(n)} mensajes pendientes`);

/** The one question of the panel: is the data reaching the broker? */
export function verdict(status: GatewayStatus, change: Trend): Verdict {
  const { OPCUA, MQTT } = status.links;
  const { buffered } = status.messages;
  if (MQTT.status === 'DOWN' && OPCUA.status === 'DOWN') {
    return {
      tone: 'alarm',
      title: 'No está llegando nada al broker',
      detail: `Ni la planta ni el broker responden. Hay ${pending(buffered)} en el buffer.`,
    };
  }
  if (MQTT.status === 'DOWN') {
    return {
      tone: 'alarm',
      title: 'Los datos no están llegando al broker',
      detail: `Se guardan en disco (${pending(buffered)}) y se enviarán en orden cuando vuelva.`,
    };
  }
  if (OPCUA.status === 'DOWN') {
    return {
      tone: 'alarm',
      title: 'No llegan datos de la planta',
      detail: 'El broker está conectado, pero la pasarela no puede leer el servidor OPC UA.',
    };
  }
  if (buffered > BACKLOG) {
    return {
      tone: 'warn',
      title:
        change === 'draining'
          ? 'Llegando con retraso: enviando lo pendiente'
          : 'Los datos se están acumulando',
      detail:
        change === 'draining'
          ? `Quedan ${pending(buffered)}; los datos llegan con su hora original.`
          : `Hay ${pending(buffered)} aunque el broker figura conectado. Revisa el último error.`,
    };
  }
  const notGood = status.tags.filter((t) => t.quality !== 'GOOD').length;
  if (notGood > 0) {
    return {
      tone: 'warn',
      title: 'Los datos llegan, pero no todos son fiables',
      detail: `${notGood} de ${status.tags.length} etiquetas no tienen calidad buena.`,
    };
  }
  return {
    tone: 'ok',
    title: 'Los datos están llegando al broker',
    detail: 'Planta y broker conectados, sin mensajes atrasados.',
  };
}

export type ErrorState = 'current' | 'resolved' | 'unknown';

/**
 * The gateway keeps the last error after it is solved, so the link says whether it still holds.
 * A broker can also be connected and refuse a message: then the backlog does not go away.
 */
export function errorState(
  error: Problem,
  status: GatewayStatus,
  change: Trend,
): ErrorState {
  if (error.source === 'BUFFER') return 'unknown';
  const link = status.links[error.source];
  if (link.status === 'DOWN') return 'current';
  const stuck = status.messages.buffered > BACKLOG && change !== 'draining';
  return error.source === 'MQTT' && stuck ? 'current' : 'resolved';
}
