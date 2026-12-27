import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import { Alert } from './Alert';

describe('Alert', () => {
  afterEach(cleanup);

  it('announces an error and keeps its trailing action inside the alert', () => {
    render(<Alert tone="danger" action={<button type="button">Retry</button>}>Upstream unavailable.</Alert>);
    const alert = screen.getByRole('alert');
    expect(alert).toHaveTextContent('Upstream unavailable.');
    expect(alert).toContainElement(screen.getByRole('button', { name: 'Retry' }));
    expect(alert.querySelector('svg.ck-alert-icon')).not.toBeNull();
  });

  it('does not announce a notice that is not an error', () => {
    render(<Alert tone="info">Click any request title to view the timeline.</Alert>);
    expect(screen.queryByRole('alert')).toBeNull();
    expect(screen.getByText(/Click any request title/).closest('.ck-alert')).toHaveClass('ck-alert-b');
  });

  it('draws its icon rather than spelling one in text', () => {
    const { container } = render(<Alert tone="success">Saved.</Alert>);
    expect(container.textContent).toBe('Saved.');
  });
});
