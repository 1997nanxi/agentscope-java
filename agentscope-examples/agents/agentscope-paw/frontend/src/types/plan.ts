export type PlanStatus =
  | 'DRAFT' | 'PENDING_APPROVAL' | 'APPROVED'
  | 'EXECUTING' | 'COMPLETED' | 'FAILED' | 'REJECTED';

export type StepStatus =
  | 'PENDING' | 'RUNNING' | 'WAITING_CONFIRM'
  | 'COMPLETED' | 'FAILED' | 'SKIPPED';

export type ConfirmPolicy = 'AUTO' | 'ASK' | 'DENY';

export interface PlanStep {
  id: string;
  order: number;
  title: string;
  tool?: string;
  status: StepStatus;
  confirmPolicy: ConfirmPolicy;
  dependsOn: string[];
  result?: string;
  errorMessage?: string;
  startedAt?: string;
  completedAt?: string;
}

export interface TaskPlan {
  id: string;
  title: string;
  description: string;
  status: PlanStatus;
  steps: PlanStep[];
  currentStepIndex: number;
  createdAt: string;
  updatedAt: string;
}
