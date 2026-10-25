import { zodResolver } from '@hookform/resolvers/zod';
import { Button, Group, Modal, Stack, Textarea, TextInput } from '@mantine/core';
import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { applyServerErrors } from '@/api/form-errors';
import { ErrorAlert } from '@/components/ErrorAlert';
import { useTranslateMessage } from '@/i18n/messages';
import { LIMITS } from '@/lib/limits';

import { useCreateWorkspace, type Workspace } from './api';
import { descriptionForRequest, workspaceDescriptionSchema, workspaceNameSchema } from './schemas';

const createSchema = z.object({
  name: workspaceNameSchema,
  description: workspaceDescriptionSchema,
});

type CreateValues = z.infer<typeof createSchema>;

interface CreateWorkspaceModalProps {
  opened: boolean;
  onClose: () => void;
  onCreated: (workspace: Workspace) => void;
}

/** Creates a TEAM workspace; the creator becomes its owner (contract `createWorkspace`). */
export function CreateWorkspaceModal({ opened, onClose, onCreated }: CreateWorkspaceModalProps) {
  const { t } = useTranslation('workspace');
  const { t: tCommon } = useTranslation();
  const translate = useTranslateMessage();
  const create = useCreateWorkspace();
  const [formError, setFormError] = useState<unknown>(null);
  const {
    register,
    handleSubmit,
    setError,
    reset,
    formState: { errors },
  } = useForm<CreateValues>({
    resolver: zodResolver(createSchema),
    defaultValues: { name: '', description: '' },
  });

  const close = () => {
    reset();
    setFormError(null);
    create.reset();
    onClose();
  };

  const onSubmit = handleSubmit(({ name, description }) => {
    setFormError(null);
    create.mutate(
      { name, description: descriptionForRequest(description) },
      {
        onSuccess: (workspace) => {
          reset();
          onCreated(workspace);
        },
        onError: (error) => {
          if (!applyServerErrors(error, setError, ['name', 'description'])) {
            setFormError(error);
          }
        },
      },
    );
  });

  return (
    <Modal
      opened={opened}
      onClose={close}
      title={t('create.title')}
      closeButtonProps={{ 'aria-label': tCommon('actions.close') }}
    >
      <form noValidate onSubmit={(event) => void onSubmit(event)}>
        <Stack gap="md">
          {formError ? (
            <ErrorAlert
              error={formError}
              overrides={{ LIMIT_EXCEEDED: 'workspace:create.limitExceeded' }}
              focusOnShow
            />
          ) : null}
          <TextInput
            label={t('create.name')}
            required
            data-autofocus
            error={translate(errors.name?.message)}
            {...register('name')}
          />
          <Textarea
            label={t('create.description')}
            description={t('create.descriptionHint', LIMITS)}
            autosize
            minRows={2}
            maxRows={6}
            error={translate(errors.description?.message)}
            {...register('description')}
          />
          <Group justify="flex-end" gap="sm">
            <Button variant="default" onClick={close}>
              {tCommon('actions.cancel')}
            </Button>
            <Button type="submit" loading={create.isPending}>
              {t('create.submit')}
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
