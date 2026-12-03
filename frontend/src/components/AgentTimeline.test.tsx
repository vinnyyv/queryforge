import { render, screen } from '@testing-library/react';
import AgentTimeline from './AgentTimeline';
import type { TimelineItem } from '../lib/agentRun';

const base = { status: 'ok' as const, startedAt: 0, endedAt: 1 };

describe('AgentTimeline (English step labels)', () => {
  it('renders the English route and critic steps produced by the backend', () => {
    const items: TimelineItem[] = [
      { ...base, id: '1', kind: 'route', round: 0, output: 'Route: COMPLEX (tools=true, critic=true, maxRounds=10)\nReason: matched strict metric term' },
      { ...base, id: '2', kind: 'reflection', round: 4, output: 'Critic approved the result' },
      { ...base, id: '3', kind: 'tool', round: 2, name: 'execute_sql', input: '{"sql":"SELEC 1"}', status: 'error',
        output: '{"error":"SQL_REJECTED","code":"PARSE_ERROR","message":"SQL rejected by validation: SQL could not be parsed"}' },
    ];
    render(<AgentTimeline items={items} />);
    expect(screen.getByText('complex question')).toBeInTheDocument();
    expect(screen.getByText('Critic approved')).toBeInTheDocument();
    expect(screen.getByText('PARSE_ERROR')).toBeInTheDocument();
    expect(screen.getByText(/SQL rejected by validation/)).toBeInTheDocument();
  });

});
