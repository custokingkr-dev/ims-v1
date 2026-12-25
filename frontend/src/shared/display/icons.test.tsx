import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { NavIcon } from './icons';
import { OPERATOR_SUPERADMIN_NAV_SECTIONS } from '../../pages/workspace/config';

describe('NavIcon', () => {
  it('renders a menu icon for Student Data Export', () => {
    const { container } = render(<NavIcon panelKey="studentexport" />);

    expect(container.querySelector('svg')).not.toBeNull();
  });

  it('draws an icon for every operator superadmin nav entry', () => {
    for (const section of OPERATOR_SUPERADMIN_NAV_SECTIONS) {
      for (const item of section.items) {
        const { container, unmount } = render(<NavIcon panelKey={item.key} />);
        expect(container.querySelector('svg'), item.key).not.toBeNull();
        unmount();
      }
    }
  });
});
