/** @vitest-environment jsdom */

import { cleanup, render, screen } from '@testing-library/react';
import i18n from 'i18next';
import { I18nextProvider, initReactI18next } from 'react-i18next';
import { afterEach, describe, expect, it } from 'vitest';
import enEnrollments from '@/locales/en/enrollments.json';
import frEnrollments from '@/locales/fr/enrollments.json';
import { EnrollmentContactEmailLabel } from './enrollment-contact-email-label';

function renderLabel(deliveryAvailable: boolean, lng: 'en' | 'fr') {
  const instance = i18n.createInstance();
  void instance.use(initReactI18next).init({
    lng,
    resources: { en: { enrollments: enEnrollments }, fr: { enrollments: frEnrollments } },
  });
  return render(
    <I18nextProvider i18n={instance}>
      <EnrollmentContactEmailLabel htmlFor="enr-email" deliveryAvailable={deliveryAvailable} />
    </I18nextProvider>,
  );
}

describe('EnrollmentContactEmailLabel (#1308)', () => {
  afterEach(() => cleanup());

  it.each([
    ['en', '(optional)'],
    ['fr', '(optionnel)'],
  ] as const)('says optional with no usable delivery connector (%s)', (lng, weight) => {
    renderLabel(false, lng);
    expect(screen.getByTestId('enrollment-contact-email-weight').textContent).toBe(weight);
    expect(screen.queryByTestId('enrollment-contact-email-hint')).toBeNull();
  });

  it.each([
    ['en', '(recommended)', 'send the QR'],
    ['fr', '(recommandé)', 'envoyer le QR'],
  ] as const)('says recommended and why when a connector can send (%s)', (lng, weight, why) => {
    renderLabel(true, lng);
    expect(screen.getByTestId('enrollment-contact-email-weight').textContent).toBe(weight);
    expect(screen.getByTestId('enrollment-contact-email-hint').textContent).toContain(why);
  });
});
