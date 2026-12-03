import { act, fireEvent, render, screen } from '@testing-library/react';
import { Link, MemoryRouter, Route, Routes } from 'react-router-dom';
import WorkspacePage from '../pages/WorkspacePage';
import { loadStored, saveStored, WorkspaceProvider } from './WorkspaceContext';
import { newRun } from './agentRun';

beforeEach(() => sessionStorage.clear());

function app() {
  return render(
    <MemoryRouter initialEntries={['/workspace']}>
      <WorkspaceProvider>
        <Link to="/history">go history</Link>
        <Link to="/workspace">go workspace</Link>
        <Routes>
          <Route path="/workspace" element={<WorkspacePage />} />
          <Route path="/history" element={<p>History page</p>} />
        </Routes>
      </WorkspaceProvider>
    </MemoryRouter>,
  );
}

describe('Workspace state across navigation', () => {
  it('keeps previous runs and the unsent draft after visiting History', () => {
    const done = { ...newRun('Which film was rented the most times?'), status: 'done' as const, endedAt: Date.now(),
      done: { conversationId: 'c1', traceId: 1, success: true, answer: 'BUCKET BROTHERHOOD was rented 34 times.', sql: 'SELECT 1', queryResult: null, chartOption: null } };
    saveStored({ runs: [done], question: '', conversationId: 'c1' });
    app();

    fireEvent.change(screen.getByRole('textbox'), { target: { value: 'What about second place?' } });
    act(() => { fireEvent.click(screen.getByText('go history')); });
    expect(screen.getByText('History page')).toBeInTheDocument();
    expect(screen.queryByText(/BUCKET BROTHERHOOD/)).not.toBeInTheDocument();

    act(() => { fireEvent.click(screen.getByText('go workspace')); });
    expect(screen.getByText(/BUCKET BROTHERHOOD was rented 34 times/)).toBeInTheDocument();
    expect(screen.getByRole('textbox')).toHaveValue('What about second place?');
  });
});

describe('sessionStorage persistence', () => {
  it('round-trips runs, draft and conversation id', () => {
    const r = { ...newRun('q1'), status: 'done' as const };
    saveStored({ runs: [r], question: 'draft', conversationId: 'c9' });
    const s = loadStored();
    expect(s.runs).toHaveLength(1);
    expect(s.question).toBe('draft');
    expect(s.conversationId).toBe('c9');
  });

  it('marks a run that was still streaming as interrupted after a reload', () => {
    saveStored({ runs: [newRun('still running')], question: '', conversationId: null });
    const s = loadStored();
    expect(s.runs[0].status).toBe('error');
    expect(s.runs[0].error?.code).toBe('INTERRUPTED');
  });

  it('drops large image attachments instead of failing to save', () => {
    const big = 'data:image/png;base64,' + 'A'.repeat(400_000);
    saveStored({ runs: [{ ...newRun('with image', big), status: 'done' as const }], question: '', conversationId: null });
    expect(loadStored().runs[0].image).toBeNull();
  });
});
