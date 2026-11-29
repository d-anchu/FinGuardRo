// SPDX-License-Identifier: MIT
pragma solidity ^0.8.20;

import "@openzeppelin/contracts/token/ERC20/ERC20.sol";
import "@openzeppelin/contracts/access/Ownable.sol";

/// FinGuard TEST USDC — testnet demo token, NO VALUE. Not issued by Circle.
contract FinGuardTestUSDC is ERC20, Ownable {
    constructor() ERC20("FinGuard Test USDC", "tUSDC") Ownable(msg.sender) {}

    // Real USDC uses 6 decimal places instead of Ethereum's default 18
    function decimals() public pure override returns (uint8) {
        return 6;
    }

    // Allows only the Treasury (contract deployer) to create new test tokens
    function mint(address to, uint256 amount) external onlyOwner {
        _mint(to, amount);
    }
}