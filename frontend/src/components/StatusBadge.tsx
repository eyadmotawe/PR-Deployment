import {
  Archive,
  CheckCircle,
  CircleNotch,
  Clock,
  Prohibit,
  Queue,
  XCircle,
} from "@phosphor-icons/react";
import type { DeploymentStatus } from "../types";

const STATUS_META: Record<DeploymentStatus, { label: string }> = {
  PENDING_APPROVAL: { label: "Pending Approval" },
  QUEUED: { label: "Queued" },
  BUILDING: { label: "Building" },
  READY: { label: "Ready" },
  FAILED: { label: "Failed" },
  REJECTED: { label: "Rejected" },
  DESTROYED: { label: "Destroyed" },
};

export function statusLabel(status: DeploymentStatus): string {
  return STATUS_META[status].label;
}

export function StatusBadge({ status }: { status: DeploymentStatus }) {
  return (
    <span className={`badge status-${status}`}>
      <StatusIcon status={status} />
      <span>{STATUS_META[status].label}</span>
    </span>
  );
}

function StatusIcon({ status }: { status: DeploymentStatus }) {
  switch (status) {
    case "PENDING_APPROVAL":
      return <Clock size={14} weight="regular" aria-hidden="true" />;
    case "QUEUED":
      return <Queue size={14} weight="regular" aria-hidden="true" />;
    case "BUILDING":
      return <CircleNotch size={14} weight="regular" className="spin-icon" aria-hidden="true" />;
    case "READY":
      return <CheckCircle size={14} weight="regular" aria-hidden="true" />;
    case "FAILED":
      return <XCircle size={14} weight="regular" aria-hidden="true" />;
    case "REJECTED":
      return <Prohibit size={14} weight="regular" aria-hidden="true" />;
    case "DESTROYED":
      return <Archive size={14} weight="regular" aria-hidden="true" />;
  }
}
