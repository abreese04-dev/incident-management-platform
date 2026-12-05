variable "region" {
  description = "AWS region."
  type        = string
  default     = "us-east-1"
}

variable "instance_type" {
  description = "EC2 instance type. t3.small (2 GiB) fits the stack with a swap file; t3.medium gives more headroom."
  type        = string
  default     = "t3.small"
}

variable "root_volume_gb" {
  description = "Root EBS volume size (holds Docker images and the Postgres volume)."
  type        = number
  default     = 20
}

variable "github_repo" {
  description = "GitHub repository (owner/name) allowed to deploy via OIDC."
  type        = string
  default     = "abreese04-dev/incident-management-platform"
}

variable "create_github_oidc_provider" {
  description = "Set false if the account already has the token.actions.githubusercontent.com OIDC provider."
  type        = bool
  default     = true
}

variable "domain_name" {
  description = "Optional DNS name pointing at the Elastic IP. When set, Caddy obtains a Let's Encrypt certificate and cookies are marked Secure. Empty = plain HTTP on the IP."
  type        = string
  default     = ""
}

variable "allowed_cidrs" {
  description = "CIDRs allowed to reach HTTP/HTTPS."
  type        = list(string)
  default     = ["0.0.0.0/0"]
}

variable "backup_retention_days" {
  description = "Daily EBS snapshots to keep (Data Lifecycle Manager)."
  type        = number
  default     = 7
}
