import { useEffect, useMemo, useRef } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { zodResolver } from '@hookform/resolvers/zod';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { EnrollmentIdentityFormFields } from '@/components/feature/enrollment-identity-fields';
import { EnrollmentContactEmailLabel } from '@/components/feature/enrollment-contact-email-label';
import { ReasonFieldRow } from '@/components/feature/reason-field-row';
import { Alert } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Dialog } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Select } from '@/components/ui/select';
import { useDemoModeSession } from '@/context/use-demo-mode-session';
import { useToast } from '@/context/use-toast';
import { useIntegrations } from '@/hooks/use-integrations';
import { orvalPagedBody } from '@/hooks/use-paginated-orval';
import { ApiError } from '@/lib/api-client';
import { getTranslatedApiError, parseProblemParameters } from '@/lib/api-error-i18n';
import { enrollmentDemoPresets, isDemoMode } from '@/lib/demo-mode';
import {
  enrollmentNameField,
  enrollmentUserIdField,
  enrollmentIntegrationKind,
  enrollmentUserIdForCreate,
  ENROLLMENT_NAME_MAX_LENGTH,
  ENROLLMENT_USER_ID_MAX_LENGTH,
} from '@/lib/enrollment-identity';
import { reenrollInitialValues, type ReenrollSource } from '@/lib/enrollment-reenroll';
import { isPhoneNumberInputValid, normalizePhoneNumberInput } from '@/lib/phone-number';
import { create1, reenroll as reenrollEnrollment, search1, useCapability } from '@/generated/admin-api/enrollments/enrollments';
import { getById1, getGetById1QueryKey } from '@/generated/admin-api/integrations/integrations';
import type {
  EnrollmentCreateRequestDto,
  EnrollmentCreateResponseDto,
  EnrollmentResponseDto,
  IntegrationResponseDto,
  QrDeliveryCapabilityDto,
} from '@/generated/admin-api/model';

interface EnrollmentCreateDialogProps {
  open: boolean;
  onClose: () => void;
  /** Prefix for field ids. The list keeps `enr` so existing walks still find them. */
  idPrefix?: string;
  initialIntegrationId?: string;
  mode?: 'create' | 'reenroll';
  source?: ReenrollSource | null;
}

/**
 * Shared enrollment invitation dialog. Create starts blank. Re-enroll freezes the source
 * identity at open and posts to the dedicated path, which has no integration id (#1788).
 */
export function EnrollmentCreateDialog({
  open,
  onClose,
  idPrefix = 'enr',
  initialIntegrationId = '',
  mode = 'create',
  source = null,
}: EnrollmentCreateDialogProps) {
  const { t } = useTranslation('enrollments');
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const { sessionDemoOn } = useDemoModeSession();
  const { list: integrations, isLoading: loadingIntegrations } = useIntegrations();
  const { toast } = useToast();
  const { data: rawCapability } = useCapability({ query: { enabled: open, staleTime: 10_000, retry: false } });
  const deliveryAvailable = (rawCapability as unknown as QrDeliveryCapabilityDto | undefined)?.available === true;
  const reenroll = mode === 'reenroll';
  const sourceRef = useRef(source);
  sourceRef.current = source;

  const createSchema = useMemo(
    () =>
      z
        .object({
          integrationId: reenroll ? z.string() : z.string().min(1, t('validation.selectIntegration')),
          name: enrollmentNameField(
            t('validation.nameRequired'),
            t('validation.nameMax', { n: ENROLLMENT_NAME_MAX_LENGTH }),
          ),
          contactEmail: z.string().email(t('validation.invalidEmail')).optional().or(z.literal('')),
          contactPhoneNumber: z
            .string()
            .refine((value) => value === '' || isPhoneNumberInputValid(value), t('validation.invalidPhone'))
            .optional()
            .or(z.literal('')),
          userIdentifier: enrollmentUserIdField(
            t('validation.userIdMax', { n: ENROLLMENT_USER_ID_MAX_LENGTH }),
          ),
          useCustomInvitationExpiry: z.boolean(),
          invitationExpiresLocal: z.string().optional(),
          reason: z.string().optional(),
        })
        .superRefine((data, ctx) => {
          if (reenroll && (data.reason ?? '').trim().length < 10) {
            ctx.addIssue({
              code: z.ZodIssueCode.custom,
              message: t('validation.reasonMin'),
              path: ['reason'],
            });
          }
          if (!data.useCustomInvitationExpiry) {
            return;
          }
          const raw = data.invitationExpiresLocal?.trim() ?? '';
          if (raw === '') {
            ctx.addIssue({
              code: z.ZodIssueCode.custom,
              message: t('validation.invitationExpiryRequired'),
              path: ['invitationExpiresLocal'],
            });
            return;
          }
          const parsed = new Date(raw);
          if (Number.isNaN(parsed.getTime())) {
            ctx.addIssue({
              code: z.ZodIssueCode.custom,
              message: t('validation.invitationExpiryInvalid'),
              path: ['invitationExpiresLocal'],
            });
            return;
          }
          if (parsed.getTime() <= Date.now()) {
            ctx.addIssue({
              code: z.ZodIssueCode.custom,
              message: t('validation.invitationExpiryFuture'),
              path: ['invitationExpiresLocal'],
            });
          }
        }),
    [t, reenroll],
  );
  type CreateFormValues = z.infer<typeof createSchema>;

  const freshDefaults = useMemo(
    (): CreateFormValues => ({
      integrationId: initialIntegrationId ?? '',
      name: '',
      contactEmail: '',
      contactPhoneNumber: '',
      userIdentifier: '',
      useCustomInvitationExpiry: false,
      invitationExpiresLocal: '',
      reason: '',
    }),
    [initialIntegrationId],
  );

  const {
    register,
    handleSubmit,
    reset,
    getValues,
    setValue,
    watch,
    formState: { errors },
  } = useForm<CreateFormValues>({
    resolver: zodResolver(createSchema),
    defaultValues: freshDefaults,
  });

  useEffect(() => {
    if (!open || reenroll) return;
    reset(freshDefaults);
  }, [open, reenroll, freshDefaults, reset]);

  useEffect(() => {
    if (!open || !reenroll) return;
    const current = sourceRef.current;
    if (!current) return;
    const seeded = reenrollInitialValues(current);
    reset({
      integrationId: current.integrationId != null ? String(current.integrationId) : '',
      name: seeded.name,
      contactEmail: seeded.contactEmail,
      contactPhoneNumber: seeded.contactPhoneNumber,
      userIdentifier: seeded.userIdentifier,
      useCustomInvitationExpiry: false,
      invitationExpiresLocal: '',
      reason: '',
    });
  }, [open, reenroll, reset]);

  const integrationId = reenroll ? source?.integrationId : Number(watch('integrationId'));
  const listedIntegration = integrations.find((item) => item.id === integrationId);
  const needsIntegrationFetch =
    open
    && reenroll
    && source?.integrationId != null
    && !loadingIntegrations
    && listedIntegration == null;
  const fetchedIntegration = useQuery({
    queryKey:
      source?.integrationId != null
        ? getGetById1QueryKey(source.integrationId)
        : ['reenroll-integration', 'none'],
    enabled: needsIntegrationFetch,
    queryFn: () => getById1(source!.integrationId!) as Promise<IntegrationResponseDto>,
    retry: false,
  });
  const fetched = needsIntegrationFetch ? fetchedIntegration.data : undefined;
  const integration = listedIntegration ?? fetched;
  const integrationKnown = integration != null && typeof integration.operational === 'boolean';
  const integrationInactive = reenroll && integration?.operational === false;
  const integrationUnconfirmed =
    reenroll && source?.integrationId != null && !integrationKnown;
  const integrationLoadFailed =
    integrationUnconfirmed && needsIntegrationFetch && (fetchedIntegration.isError || fetchedIntegration.isSuccess);
  const reason = watch('reason') ?? '';
  const reasonReady = !reenroll || reason.trim().length >= 10;

  const watchedUserId = (watch('userIdentifier') ?? '').trim();
  const sourceIntegrationId = source?.integrationId;
  const sameUserQuery = useQuery({
    queryKey: ['reenroll-same-user', sourceIntegrationId, watchedUserId],
    enabled: open && reenroll && watchedUserId !== '' && sourceIntegrationId != null,
    queryFn: async ({ signal }) => {
      let page = 0;
      let totalPages = 1;
      while (page < totalPages) {
        const result = await orvalPagedBody<EnrollmentResponseDto>(
          search1({
            integrationId: sourceIntegrationId ?? undefined,
            status: 'VERIFIED',
            active: true,
            sort: ['enrollmentId,asc'],
            size: 100,
            page,
          }, { signal }),
        );
        if (result.content?.some(
          row => row.userIdentifier === watchedUserId && row.enrollmentActive === true,
        )) {
          return true;
        }
        totalPages = result.page?.totalPages ?? 1;
        page += 1;
      }
      return false;
    },
    staleTime: 30_000,
  });
  const sameUserWarning = reenroll && sameUserQuery.data === true;

  const createMutation = useMutation({
    mutationFn: async (payload: EnrollmentCreateRequestDto & { reason?: string }) => {
      if (reenroll && source) {
        const res = await reenrollEnrollment(source.enrollmentId, {
          name: payload.name,
          reason: payload.reason ?? '',
          ...(payload.contactEmail ? { contactEmail: payload.contactEmail } : {}),
          ...(payload.contactPhoneNumber ? { contactPhoneNumber: payload.contactPhoneNumber } : {}),
          ...(payload.userIdentifier ? { userIdentifier: payload.userIdentifier } : {}),
          ...(payload.expiresAt ? { expiresAt: payload.expiresAt } : {}),
        });
        return res as unknown as EnrollmentCreateResponseDto;
      }
      const res = await create1(payload);
      return res as unknown as EnrollmentCreateResponseDto;
    },
    onSuccess: (enrollment, variables) => {
      void queryClient.invalidateQueries({ queryKey: ['enrollments'] });
      void queryClient.invalidateQueries({ queryKey: ['stats'] });
      toast(
        reenroll
          ? t('reenroll.successMessage', { name: variables.name, id: source?.enrollmentId })
          : t('create.successMessage', { name: variables.name }),
        'success',
      );
      handleClose();
      navigate(`/enrollments/${enrollment.enrollmentId}`);
    },
    onError: (error) => {
      if (reenroll && error instanceof ApiError && error.status === 404) {
        toast(getTranslatedApiError(error, t, t('reenroll.errorGeneric')), 'error');
        handleClose();
        navigate('/enrollments');
      }
    },
  });

  const existingEnrollmentId =
    createMutation.error instanceof ApiError
      ? parseProblemParameters(createMutation.error.problemDetail)?.existingEnrollmentId
      : undefined;

  function handleClose() {
    reset(reenroll && sourceRef.current ? currentReenrollDefaults(sourceRef.current) : freshDefaults);
    createMutation.reset();
    onClose();
  }

  const onSubmit = (values: CreateFormValues) => {
    if (createMutation.isPending || integrationInactive || integrationUnconfirmed) return;
    const payload: EnrollmentCreateRequestDto & { reason?: string } = {
      integrationId: reenroll ? 0 : parseInt(values.integrationId, 10),
      name: values.name,
      contactEmail: values.contactEmail || undefined,
      contactPhoneNumber: normalizePhoneNumberInput(values.contactPhoneNumber),
      userIdentifier: enrollmentUserIdForCreate(values.userIdentifier),
    };
    if (values.useCustomInvitationExpiry && values.invitationExpiresLocal?.trim()) {
      payload.expiresAt = new Date(values.invitationExpiresLocal.trim()).toISOString();
    }
    if (reenroll) {
      payload.reason = values.reason;
      delete (payload as { integrationId?: number }).integrationId;
    }
    createMutation.mutate(payload);
  };

  const field = (suffix: string) => `${idPrefix}-${suffix}`;
  const formId = field('form');
  const formVisible = reenroll || loadingIntegrations || integrations.length > 0;
  const submitForm = handleSubmit(onSubmit);

  return (
    <Dialog
      open={open}
      onClose={handleClose}
      title={reenroll ? t('reenroll.title') : t('create.title')}
      size="md"
      dismissible={false}
      footer={
        formVisible ? (
          <div className="space-y-3">
            {reenroll && (
              <div className="space-y-1">
                <ReasonFieldRow
                  presetGroup="enrollment_reenroll"
                  idPrefix={idPrefix}
                  inputId={field('reason')}
                  value={reason}
                  onChange={(value) => setValue('reason', value, { shouldValidate: true, shouldDirty: true })}
                  label={t('detail.revokeReasonLabel')}
                  placeholder={t('reenroll.reasonPlaceholder')}
                  showMinLengthError={reason.trim().length > 0 && reason.trim().length < 10}
                  minLengthErrorTone="required"
                />
                <p className="text-xs text-fg-muted">{t('reenroll.reasonHelp', { id: source?.enrollmentId })}</p>
              </div>
            )}
            <div className="space-y-2 border-2 border-fg/20 p-3">
              <label className="flex items-start gap-3 cursor-pointer select-none">
                <input
                  id={field('custom-invite-expiry')}
                  type="checkbox"
                  className="mt-0.5 size-4 accent-accent"
                  {...register('useCustomInvitationExpiry')}
                />
                <div>
                  <p className="text-sm font-bold">{t('create.customInvitationExpiry')}</p>
                  <p className="text-xs text-fg-muted mt-0.5 leading-relaxed">{t('create.customInvitationExpiryHint')}</p>
                </div>
              </label>
              {watch('useCustomInvitationExpiry') && (
                <div className="space-y-1 pt-1">
                  <Label htmlFor={field('invite-exp')}>{t('create.invitationExpiryDatetime')}</Label>
                  <Input
                    id={field('invite-exp')}
                    type="datetime-local"
                    error={errors.invitationExpiresLocal?.message}
                    {...register('invitationExpiresLocal')}
                  />
                </div>
              )}
            </div>
            {createMutation.isError && !(reenroll && createMutation.error instanceof ApiError && createMutation.error.status === 404) && (
              <Alert variant="error">
                {getTranslatedApiError(createMutation.error, t, reenroll ? t('reenroll.errorGeneric') : t('create.errorCreate'))}
                {existingEnrollmentId != null && (
                  <>
                    {' '}
                    <Link to={`/enrollments/${existingEnrollmentId}`} className="font-medium underline">
                      {t('create.openExistingEnrollment', { id: existingEnrollmentId })}
                    </Link>
                  </>
                )}
              </Alert>
            )}
            <div className="flex justify-end gap-2">
              <Button type="button" variant="ghost" onClick={handleClose}>
                {t('create.cancel')}
              </Button>
              <Button
                type="button"
                onClick={submitForm}
                isLoading={createMutation.isPending}
                disabled={
                  createMutation.isPending || !reasonReady || integrationInactive || integrationUnconfirmed
                }
              >
                {reenroll ? t('reenroll.submit') : t('create.submit')}
              </Button>
            </div>
          </div>
        ) : undefined
      }
    >
      {!formVisible ? (
        <Alert variant="warning">
          {t('create.noIntegration')}{' '}
          <Link to="/integrations" className="font-medium text-accent underline">
            {t('create.createIntegrationFirst')}
          </Link>
          .
        </Alert>
      ) : (
        <form id={formId} onSubmit={submitForm} className="space-y-4">
          {reenroll && source && (
            <p className="text-sm text-fg-muted">
              {t('reenroll.subtitle', { id: source.enrollmentId, name: reenrollInitialValues(source).name })}
            </p>
          )}
          {isDemoMode && sessionDemoOn && !reenroll && (
            <div className="flex flex-wrap items-center gap-2 p-2 border-2 border-accent/30 bg-accent/5">
              <span className="text-xs font-bold text-fg-muted uppercase tracking-wider">{t('create.fillDemo')}</span>
              {enrollmentDemoPresets.map((preset) => (
                <Button
                  key={preset.id}
                  type="button"
                  variant="secondary"
                  size="sm"
                  onClick={() =>
                    reset({
                      ...preset.values,
                      integrationId: getValues('integrationId') || initialIntegrationId || '',
                      useCustomInvitationExpiry: false,
                      invitationExpiresLocal: '',
                      reason: '',
                    })
                  }
                >
                  {preset.label}
                </Button>
              ))}
            </div>
          )}
          {reenroll ? (
            <div className="space-y-1">
              <Label>{t('create.integration')}</Label>
              <p className="text-sm font-medium" data-testid="reenroll-integration">
                {integration?.name
                  ?? integration?.code
                  ?? source?.integrationName
                  ?? (source?.integrationId != null ? `#${source.integrationId}` : '—')}
              </p>
            </div>
          ) : (
            <div className="space-y-1">
              <Label htmlFor={field('integration')}>{t('create.integration')}</Label>
              <Select
                id={field('integration')}
                disabled={loadingIntegrations}
                error={errors.integrationId?.message}
                {...register('integrationId')}
              >
                <option value="">{t('create.integrationPlaceholder')}</option>
                {integrations.map((item) => (
                  <option key={item.id} value={item.id}>
                    {item.code} — {item.name ?? item.code}
                  </option>
                ))}
              </Select>
            </div>
          )}

          {integrationInactive && source?.integrationId != null && (
            <Alert variant="warning">
              {t('reenroll.integrationInactive')}{' '}
              <Link to={`/integrations/${source.integrationId}`} className="font-medium underline">
                {t('reenroll.openIntegration')}
              </Link>
            </Alert>
          )}
          {integrationLoadFailed && (
            <Alert variant="error" data-testid="reenroll-integration-unavailable">
              {t('reenroll.integrationUnavailable')}
            </Alert>
          )}

          <EnrollmentIdentityFormFields
            nameLabel={t('create.name')}
            name={{
              id: field('name'),
              registration: register('name'),
              error: errors.name?.message,
              placeholder: t('create.namePlaceholder'),
            }}
            userId={{
              id: field('uid'),
              registration: register('userIdentifier'),
              error: errors.userIdentifier?.message,
            }}
            userIdentifier={watch('userIdentifier') ?? ''}
            integrationKind={enrollmentIntegrationKind(integration)}
            nameHelpExtra={reenroll ? t('reenroll.nameExtra') : undefined}
          />
          {sameUserWarning && <Alert variant="warning">{t('reenroll.sameUserWarning')}</Alert>}

          <div className="space-y-1">
            <EnrollmentContactEmailLabel htmlFor={field('email')} deliveryAvailable={deliveryAvailable} />
            <Input
              id={field('email')}
              type="email"
              placeholder={t('create.contactEmailPlaceholder')}
              error={errors.contactEmail?.message}
              {...register('contactEmail')}
            />
          </div>

          <div className="space-y-1">
            <Label htmlFor={field('phone')}>
              {t('create.contactPhone')}{' '}
              <span className="text-fg-muted font-normal">{t('create.contactEmailOptional')}</span>
            </Label>
            <Input
              id={field('phone')}
              placeholder={t('create.contactPhonePlaceholder')}
              error={errors.contactPhoneNumber?.message}
              {...register('contactPhoneNumber')}
            />
          </div>

        </form>
      )}
    </Dialog>
  );
}

function currentReenrollDefaults(source: ReenrollSource) {
  const seeded = reenrollInitialValues(source);
  return {
    integrationId: source.integrationId != null ? String(source.integrationId) : '',
    name: seeded.name,
    contactEmail: seeded.contactEmail,
    contactPhoneNumber: seeded.contactPhoneNumber,
    userIdentifier: seeded.userIdentifier,
    useCustomInvitationExpiry: false,
    invitationExpiresLocal: '',
    reason: '',
  };
}
