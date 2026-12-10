import { useTranslation } from 'react-i18next';
import { Label } from '@/components/ui/label';

/**
 * Label of the contact email on the enrollment create form (#1308). The field stays optional;
 * its weight depends on the instance: with a usable delivery connector, the address is what
 * makes "Send by email" possible on the record, so the form says "recommended" and why.
 */
export function EnrollmentContactEmailLabel({
  htmlFor,
  deliveryAvailable,
}: {
  htmlFor: string;
  deliveryAvailable: boolean;
}) {
  const { t } = useTranslation('enrollments');
  return (
    <>
      <Label htmlFor={htmlFor}>
        {t('create.contactEmail')}{' '}
        <span className="text-fg-muted font-normal" data-testid="enrollment-contact-email-weight">
          {deliveryAvailable ? t('create.contactEmailRecommended') : t('create.contactEmailOptional')}
        </span>
      </Label>
      {deliveryAvailable && (
        <p className="text-xs text-fg-muted" data-testid="enrollment-contact-email-hint">
          {t('create.contactEmailRecommendedHint')}
        </p>
      )}
    </>
  );
}
