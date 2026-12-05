# Runtime secrets live in SSM Parameter Store (SecureString, AWS-managed KMS key) and are
# fetched by deploy.sh on the instance. Nothing secret is stored in GitHub.
resource "random_password" "postgres" {
  length  = 32
  special = false
}

resource "random_password" "jwt" {
  length  = 64
  special = false
}

resource "aws_ssm_parameter" "postgres_password" {
  name  = "/ims/postgres_password"
  type  = "SecureString"
  value = random_password.postgres.result
}

resource "aws_ssm_parameter" "jwt_secret" {
  name  = "/ims/jwt_secret"
  type  = "SecureString"
  value = random_password.jwt.result
}

resource "aws_ssm_parameter" "site_address" {
  name  = "/ims/site_address"
  type  = "String"
  value = var.domain_name != "" ? var.domain_name : ":80"
}
