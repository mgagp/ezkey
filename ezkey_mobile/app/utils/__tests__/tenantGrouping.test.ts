import {groupEnrollmentsByInstallation} from '../tenantGrouping';
import type {StoredEnrollment} from '../../services/storage/enrollmentStorage';

function makeEnrollment(overrides: Partial<StoredEnrollment> = {}): StoredEnrollment {
  return {
    id: '1',
    integrationId: '1',
    integrationName: 'Integration',
    tenantName: 'Tenant A',
    createdAt: '2025-01-01T00:00:00.000Z',
    lastActivityAt: '2025-01-01T00:00:00.000Z',
    enrollmentProofToken: 'token',
    installation: {
      id: 'https://tenant-a.example.com',
      authUrl: 'https://tenant-a.example.com',
      host: 'tenant-a.example.com',
      name: 'Tenant A Ezkey',
    },
    ...overrides,
  };
}

describe('groupEnrollmentsByInstallation', () => {
  it('returns empty array when enrollments is empty', () => {
    expect(groupEnrollmentsByInstallation([])).toEqual([]);
  });

  it('returns one installation group for a single installation', () => {
    const enrollments = [
      makeEnrollment({id: '1', tenantName: 'Acme Corp', tenantId: 1}),
      makeEnrollment({id: '2', tenantName: 'Acme Corp', tenantId: 1}),
    ];
    const result = groupEnrollmentsByInstallation(enrollments);
    expect(result).toHaveLength(1);
    expect(result[0].installation.name).toBe('Tenant A Ezkey');
    expect(result[0].tenantGroups).toHaveLength(1);
    expect(result[0].tenantGroups[0].tenantName).toBe('Acme Corp');
    expect(result[0].tenantGroups[0].enrollments).toHaveLength(2);
  });

  it('separates enrollments by installation before tenant grouping', () => {
    const enrollments = [
      makeEnrollment({id: '1', tenantName: 'Acme Corp', tenantId: 1}),
      makeEnrollment({
        id: '2',
        tenantName: 'IT Dept',
        tenantId: 2,
        installation: {
          id: 'https://ops.example.com',
          authUrl: 'https://ops.example.com',
          host: 'ops.example.com',
          name: 'Ops Ezkey',
        },
      }),
      makeEnrollment({id: '3', tenantName: 'Acme Corp', tenantId: 1}),
    ];
    const result = groupEnrollmentsByInstallation(enrollments);
    expect(result).toHaveLength(2);
    expect(result[0].installation.name).toBe('Ops Ezkey');
    expect(result[1].installation.name).toBe('Tenant A Ezkey');
    expect(result[1].tenantGroups[0].enrollments).toHaveLength(2);
  });

  it('renders missing tenant metadata as ungrouped enrollments', () => {
    const enrollments = [
      makeEnrollment({id: '1', tenantName: '', tenantId: 1}),
      makeEnrollment({id: '2', tenantName: null as unknown as string}),
      makeEnrollment({id: '3', tenantName: '   '}),
    ];
    const result = groupEnrollmentsByInstallation(enrollments);
    expect(result).toHaveLength(1);
    expect(result[0].tenantGroups).toHaveLength(0);
    expect(result[0].ungroupedEnrollments).toHaveLength(3);
  });

  it('sorts tenant groups alphabetically inside an installation', () => {
    const enrollments = [
      makeEnrollment({id: '2', tenantName: 'Acme Corp'}),
      makeEnrollment({id: '3', tenantName: 'Zebra Inc'}),
      makeEnrollment({id: '4', tenantName: 'IT Department'}),
    ];
    const result = groupEnrollmentsByInstallation(enrollments);
    expect(result[0].tenantGroups.map(group => group.tenantName)).toEqual([
      'Acme Corp',
      'IT Department',
      'Zebra Inc',
    ]);
  });

  it('sorts enrollments within groups: newest first; favorited takes no part', () => {
    const enrollments = [
      makeEnrollment({
        id: '1',
        tenantName: 'Acme',
        createdAt: '2025-01-01T00:00:00.000Z',
        favorited: false,
      }),
      makeEnrollment({
        id: '2',
        tenantName: 'Acme',
        createdAt: '2025-01-03T00:00:00.000Z',
        favorited: true,
      }),
      makeEnrollment({
        id: '3',
        tenantName: 'Acme',
        createdAt: '2025-01-02T00:00:00.000Z',
        favorited: false,
      }),
    ];
    const result = groupEnrollmentsByInstallation(enrollments);
    expect(result[0].tenantGroups[0].enrollments.map(e => e.id)).toEqual(['2', '3', '1']);
    // ids 2,3,1 = createdAt 01-03, 01-02, 01-01: same order with or without the favorite flag
  });

  it('uses installation host as fallback display name when branding is missing', () => {
    const enrollments = [
      makeEnrollment({
        id: '1',
        tenantName: 'Acme Corp',
        installation: {
          id: 'https://fallback.example.com',
          authUrl: 'https://fallback.example.com:443/',
          name: '',
        } as unknown as StoredEnrollment['installation'],
      }),
    ];
    const result = groupEnrollmentsByInstallation(enrollments);
    expect(result[0].installation.name).toBe('fallback.example.com');
    expect(result[0].showHostHint).toBe(true);
  });

  it('groups equivalent normalized auth URLs under the same installation', () => {
    const enrollments = [
      makeEnrollment({
        id: '1',
        tenantName: 'Acme Corp',
        installation: undefined,
        authUrl: 'https://EZKEY.Acme.COM:443/',
      } as Partial<StoredEnrollment>),
      makeEnrollment({
        id: '2',
        tenantName: 'Acme Corp',
        installation: {
          id: 'https://ezkey.acme.com',
          authUrl: 'https://ezkey.acme.com',
          host: 'ezkey.acme.com',
          name: 'Acme Ezkey',
        },
      }),
    ];

    const result = groupEnrollmentsByInstallation(enrollments);

    expect(result).toHaveLength(1);
    expect(result[0].installation.id).toBe('https://ezkey.acme.com');
    expect(result[0].tenantGroups[0].enrollments).toHaveLength(2);
  });

  describe('Home order within an installation (#1904)', () => {
    const community = {
      id: 'https://community.example.com',
      authUrl: 'https://community.example.com',
      host: 'community.example.com',
      name: 'Ezkey Community',
    };
    const base = {installation: community, integrationName: 'Ezkey'};
    const admin = (
      id: string,
      adminType: 'GLOBAL_ADMIN' | 'TENANT_ADMIN',
      tenantName: string,
      enrollmentName: string,
      createdAt = '2026-12-01T00:00:00.000Z',
    ) =>
      makeEnrollment({
        ...base,
        id,
        isSystemIntegration: true,
        adminType,
        tenantName,
        enrollmentName,
        createdAt,
      });

    // The 7 enrollments observed on a Pixel against the community instance, 2026-12-17.
    const observed = () => [
      makeEnrollment({...base, id: 'demo-regular', integrationName: 'Demo Login', enrollmentName: 'demo-login-marc1', tenantName: 'Demo Login'}),
      admin('demo-admin', 'TENANT_ADMIN', 'Demo Login', 'demo-login-marc1'),
      admin('global', 'GLOBAL_ADMIN', 'Ezkey Community', 'marc'),
      makeEnrollment({...base, id: 'pam-1', integrationName: 'pam-lightsail-test', tenantName: 'pam-tenant-test1', createdAt: '2026-12-02T00:00:00.000Z'}),
      makeEnrollment({...base, id: 'pam-2', integrationName: 'pam-lightsail-test', tenantName: 'pam-tenant-test1', createdAt: '2026-12-03T00:00:00.000Z'}),
      admin('qa-apple', 'TENANT_ADMIN', 'QA-Apple', 'apple-admin'),
      admin('qa-michel', 'TENANT_ADMIN', 'QA-michel', 'michel-admin'),
    ];

    it('puts every admin card in the block on top, Global before Tenant, no tenant group for them', () => {
      const [group] = groupEnrollmentsByInstallation(observed());
      expect(group.adminEnrollments.map(e => e.id)).toEqual(['global', 'qa-apple', 'demo-admin', 'qa-michel']);
      expect(group.tenantGroups.map(t => t.tenantName)).toEqual(['Demo Login', 'pam-tenant-test1']);
      expect(group.tenantGroups[0].enrollments.map(e => e.id)).toEqual(['demo-regular']);
      expect(group.tenantGroups[1].enrollments.map(e => e.id)).toEqual(['pam-2', 'pam-1']);
      expect(group.ungroupedEnrollments).toHaveLength(0);
    });

    it('is stable when a tenant is renamed: admin order depends on role and account only', () => {
      const renamed = observed().map(e =>
        e.id === 'qa-apple' ? {...e, tenantName: 'Aaa-first'} : e,
      );
      const [group] = groupEnrollmentsByInstallation(renamed);
      expect(group.adminEnrollments.map(e => e.id)).toEqual(['global', 'qa-apple', 'demo-admin', 'qa-michel']);
    });

    it('sorts same-role admin cards by Account (case-insensitive), then newest first', () => {
      const [group] = groupEnrollmentsByInstallation([
        admin('b-old', 'TENANT_ADMIN', 'T', 'bob', '2026-12-01T00:00:00.000Z'),
        admin('b-new', 'TENANT_ADMIN', 'T', 'Bob', '2026-12-05T00:00:00.000Z'),
        admin('a', 'TENANT_ADMIN', 'T', 'alice'),
      ]);
      expect(group.adminEnrollments.map(e => e.id)).toEqual(['a', 'b-new', 'b-old']);
    });

    it('treats a regular tenant equal to the installation name as header-less, before tenant sections', () => {
      const [group] = groupEnrollmentsByInstallation([
        makeEnrollment({...base, id: 'same', tenantName: 'ezkey community'}),
        makeEnrollment({...base, id: 'none', tenantName: ''}),
        makeEnrollment({...base, id: 'biz', tenantName: 'Acme'}),
      ]);
      expect(group.ungroupedEnrollments.map(e => e.id).sort()).toEqual(['none', 'same']);
      expect(group.tenantGroups.map(t => t.tenantName)).toEqual(['Acme']);
    });
  });
});
