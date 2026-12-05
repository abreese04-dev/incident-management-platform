terraform {
  required_version = ">= 1.9"

  required_providers {
    aws    = { source = "hashicorp/aws", version = "~> 6.0" }
    random = { source = "hashicorp/random", version = "~> 3.6" }
  }

  # Recommended before a real apply: remote, encrypted state. State contains the generated
  # secrets (they are also in SSM), so never commit terraform.tfstate.
  # backend "s3" {
  #   bucket       = "<your-state-bucket>"
  #   key          = "ims/terraform.tfstate"
  #   region       = "us-east-1"
  #   encrypt      = true
  #   use_lockfile = true
  # }
}

provider "aws" {
  region = var.region
  default_tags {
    tags = { Project = "ims", ManagedBy = "terraform" }
  }
}
