import { useState } from 'react';
import { CopyButton, Status, type Tone } from '../design/ui';
import { filterTags, hasProblem } from './filter';
import { formatMoment, formatValue } from './format';
import type { GatewayStatus, Tag } from './types';

const QUALITY: Record<'GOOD' | 'UNCERTAIN' | 'BAD', { tone: Tone; label: string }> = {
  GOOD: { tone: 'ok', label: 'Buena' },
  UNCERTAIN: { tone: 'warn', label: 'Incierta' },
  BAD: { tone: 'alarm', label: 'Mala' },
};

function Row({ tag, now }: { tag: Tag; now: string }) {
  const quality = tag.quality ? QUALITY[tag.quality] : null;
  return (
    <tr className={hasProblem(tag) ? 'has-problem' : ''} data-testid={`tag-${tag.tag}`}>
      <th scope="row">
        <span className="tag-name">{tag.label ?? tag.tag}</span>
        {tag.label && <code className="tag-id muted">{tag.tag}</code>}
        {tag.error && (
          <span className="small t-bad" lang="en">
            ■ {tag.error}
          </span>
        )}
      </th>
      <td data-label="Valor" className="tag-value">
        <span>
          {formatValue(tag.value)}
          {tag.unit && <span className="muted"> {tag.unit}</span>}
        </span>
      </td>
      <td data-label="Calidad">
        <Status tone={quality?.tone ?? 'neutral'}>{quality?.label ?? 'Sin datos'}</Status>
      </td>
      <td data-label="Hora">
        {tag.sourceTimestamp ? formatMoment(tag.sourceTimestamp, now) : '—'}
      </td>
      <td data-label="Topic">
        <span className="topic">
          <code>{tag.topic}</code>
          <CopyButton text={tag.topic} label={`Copiar el topic de ${tag.label ?? tag.tag}`} />
        </span>
      </td>
    </tr>
  );
}

export function Tags({ status }: { status: GatewayStatus }) {
  const [query, setQuery] = useState('');
  const [onlyProblems, setOnlyProblems] = useState(false);
  const shown = filterTags(status.tags, query, onlyProblems);
  if (status.tags.length === 0) return <p className="muted">No hay etiquetas configuradas.</p>;
  return (
    <div className="stack">
      <div className="filters">
        <label className="field">
          Filtrar etiquetas
          <input
            type="search"
            value={query}
            placeholder="nombre, topic, nodo o unidad"
            onChange={(e) => setQuery(e.target.value)}
          />
        </label>
        <button
          type="button"
          className="btn"
          aria-pressed={onlyProblems}
          onClick={() => setOnlyProblems((v) => !v)}
        >
          Solo con problemas
        </button>
        <p className="small muted" role="status">
          {shown.length} de {status.tags.length} etiquetas
        </p>
      </div>
      {shown.length === 0 ? (
        <p className="muted">Ninguna etiqueta coincide con el filtro.</p>
      ) : (
        <table className="tags">
          <thead>
            <tr>
              <th scope="col">Etiqueta</th>
              <th scope="col">Valor</th>
              <th scope="col">Calidad</th>
              <th scope="col">Hora</th>
              <th scope="col">Topic</th>
            </tr>
          </thead>
          <tbody>
            {shown.map((tag) => (
              <Row key={tag.tag} tag={tag} now={status.timestamp} />
            ))}
          </tbody>
        </table>
      )}
    </div>
  );
}
