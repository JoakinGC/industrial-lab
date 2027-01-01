import { CopyButton, Status } from '../design/ui';
import type { SimState } from './types';

export function Links({ state, connected }: { state: SimState; connected: boolean }) {
  // The API does not publish these; they are the simulator's default ports.
  const host = window.location.hostname;
  const links = [
    { key: 'OPCUA', name: 'OPC UA', address: `opc.tcp://${host}:4840` },
    { key: 'MODBUS', name: 'Modbus TCP', address: `${host}:5020` },
  ] as const;

  return (
    <ul className="list">
      {links.map((link) => {
        const up = state.links[link.key] === 'UP';
        return (
          <li key={link.key} className="stack" data-testid={`link-${link.key}`}>
            <div className="row">
              <strong>{link.name}</strong>
              <Status tone={!connected ? 'neutral' : up ? 'ok' : 'alarm'}>
                {!connected ? 'Desconocido' : up ? 'Activo' : 'Cortado'}
              </Status>
            </div>
            <div className="row">
              <code>{link.address}</code>
              <CopyButton text={link.address} label={`Copiar la dirección ${link.name}`} />
            </div>
          </li>
        );
      })}
    </ul>
  );
}
